package com.github.mkram17.bazaarutils.utils.bazaar.market.tax;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.data.MayorPerks;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.info.MayorChangeEvent;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;

import java.time.Duration;

@BazaarUtilsModule
public class TaxContext {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(TaxContext.class);
    private static final double QUAD_TAXES_MULTIPLIER = 4.0;
    private static final double TIER_MATCH_TOLERANCE = 0.01;
    private static final String TAX_WARN_THROTTLE_KEY = "tax-misconfiguration";

    private static volatile Boolean cachedQuadTaxes = null;

    // ── Lifecycle ─────────────────────────────────────────────────────────────
    @Subscription(priority = Priority.FIRST)
    public void onMayorChange(@NotNull MayorChangeEvent event) {
        var mayor = event.getMayor();
        cachedQuadTaxes = mayor != null && mayor.getActivePerks().contains(MayorPerks.INSTANCE.getQUAD_TAXES());
    }

    // ── Public API ────────────────────────────────────────────────────────────

    public static boolean isQuadTaxes() {
        Boolean override = QUAD_TAXES_OVERRIDE.get();
        if (override != null) return override;

        if (cachedQuadTaxes == null) {
            cachedQuadTaxes = MayorPerks.INSTANCE.getQUAD_TAXES().getActive();
        }

        return cachedQuadTaxes;
    }

    /**
     * {@code key}'s recorded tier's base tax rate, multiplied by 4 when Quad Taxes is
     * active. Use everywhere tax is <em>applied</em> (sell matching, coin back-calculation,
     * etc). Tier is per-profile — see {@link ProfileFlagsStorage.Data#bazaarFlipperTier()}.
     */
    public static @NotNull TaxRate effectiveTax(@NotNull ProfileKey key) {
        TaxRate base = ProfileFlagsStorage.effectiveBazaarFlipperTier(key).getBaseTax();
        return isQuadTaxes() ? base.scaled(QUAD_TAXES_MULTIPLIER) : base;
    }

    /**
     * Strips the Quad Taxes multiplier from a raw on-screen value so it can be
     * compared against stored base tier values. Only needed in {@link #reconcileObservedTax}.
     */
    public static @NotNull TaxRate normalizeObserved(@NotNull TaxRate observed) {
        return isQuadTaxes() ? observed.scaled(1.0 / QUAD_TAXES_MULTIPLIER) : observed;
    }

    /**
     * Matches an observed product-page tax rate against {@link PlayerAccountUpgrades.BazaarFlipper}
     * tiers (after stripping Quad Taxes if active) and persists any tier change for {@code key}.
     */
    public static void reconcileObservedTax(@NotNull TaxRate observed, @NotNull ProfileKey key) {
        boolean quadTaxes = isQuadTaxes();
        TaxRate normalized = quadTaxes ? observed.scaled(1.0 / QUAD_TAXES_MULTIPLIER) : observed;
        var currentTier = ProfileFlagsStorage.get(key).bazaarFlipperTier();

        for (PlayerAccountUpgrades.BazaarFlipper tier : PlayerAccountUpgrades.BazaarFlipper.values()) {
            if (tier.getBaseTax().matches(normalized, TIER_MATCH_TOLERANCE)) {
                if (currentTier != tier) {
                    if (quadTaxes) {
                        LOG.info("Flipper tier {} → {} (observed {} [quad taxes /4 → {}])",
                                currentTier, tier, observed, normalized);
                    } else {
                        LOG.info("Flipper tier {} → {} (observed {})",
                                currentTier, tier, observed);
                    }

                    ProfileFlagsStorage.markBazaarFlipperTier(key, tier);
                    PlayerChat.info("Bazaar Flipper tier auto-detected as %s from observed tax.".formatted(tier.name()));
                }

                return;
            }
        }

        LOG.warn("Observed tax {} (normalized {}) matches no BazaarFlipper tier — ignoring",
                observed, normalized);
    }

    public static void warnTaxMisconfiguration(@NotNull String context) {
        String msg = context + " Open any Bazaar product page with sellable items in your inventory to auto-detect your Bazaar Flipper tier.";
        PlayerChat.warnThrottled(LOG, TAX_WARN_THROTTLE_KEY, Duration.ofMinutes(1), msg);
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    @DeveloperTool
    public static final DebugSelect<Boolean> QUAD_TAXES_OVERRIDE = DeveloperTools.nullableBoolean(
            "tax/quad_taxes",
            "Overrides Derpy 4x Bazaar tax detection."
    );

    public static final @NotNull DebugDumpTopic TOPIC =
            DebugDumpTopic.of("data/tax", "Tax");

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpEntry.live(TOPIC, dump -> {
        Boolean quadCached = cachedQuadTaxes;
        boolean quadLive = MayorPerks.INSTANCE.getQUAD_TAXES().getActive();
        Boolean quadOverride = QUAD_TAXES_OVERRIDE.get();
        boolean quadEffective = quadOverride != null ? quadOverride : (quadCached != null ? quadCached : quadLive);

        String effectiveTaxLabel = ProfileKey.current()
                .map(key -> ProfileFlagsStorage.peekEffectiveBazaarFlipperTier(key)
                        .map(tier -> {
                            TaxRate base = tier.getBaseTax();
                            return (quadEffective ? base.scaled(QUAD_TAXES_MULTIPLIER) : base).format();
                        })
                        .orElse("<flags unloaded>"))
                .orElse("<profile unloaded>");

        dump.field("Quad Taxes", "effective=%s (cached=%s, live=%s, override=%s)".formatted(
                        quadEffective, quadCached, quadLive, quadOverride != null ? quadOverride : "none"))
                .field("Effective Tax", effectiveTaxLabel)
                .timestamp("Last Tax Warning", PlayerChat.lastThrottledAtMs(TAX_WARN_THROTTLE_KEY));
    });
}
