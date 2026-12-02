package com.github.mkram17.bazaarutils.utils.bazaar.market.tax;

import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.features.dev.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.data.MayorPerks;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.info.MayorChangeEvent;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

@Module
public class TaxContext extends BUListener {
    private static final double QUAD_TAXES_MULTIPLIER = 4.0;
    private static final double TIER_MATCH_TOLERANCE = 0.01;
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(TaxContext.class);

    @DeveloperTool
    public static final DebugSelect<Boolean> QUAD_TAXES_OVERRIDE = DeveloperTools.nullableSelect(
            "tax/quad_taxes",
            "Overrides Derpy 4x Bazaar tax detection.",
            List.of(true, false),
            String::valueOf
    );

    private static volatile Boolean cachedQuadTaxes = null;

    private static final AtomicLong LAST_TAX_WARNING_MS = new AtomicLong(0L);
    private static final long TAX_WARN_COOLDOWN_MS = 60_000L;

    @Subscription(priority = Priority.FIRST)
    public void onMayorChange(MayorChangeEvent event) {
        var mayor = event.getMayor();
        cachedQuadTaxes = mayor != null && mayor.getActivePerks().contains(MayorPerks.INSTANCE.getQUAD_TAXES());
    }

    public static boolean isQuadTaxes() {
        Boolean override = QUAD_TAXES_OVERRIDE.get();
        if (override != null) return override;

        if (cachedQuadTaxes == null) {
            cachedQuadTaxes = MayorPerks.INSTANCE.getQUAD_TAXES().getActive();
        }

        return cachedQuadTaxes;
    }

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP = DebugDumpProvider.of("tax", 35, TaxContext::buildDebugDump);

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDump() {
        Boolean quadCached = cachedQuadTaxes;
        boolean quadLive = MayorPerks.INSTANCE.getQUAD_TAXES().getActive();
        Boolean quadOverride = QUAD_TAXES_OVERRIDE.get();
        boolean quadEffective = quadOverride != null ? quadOverride : (quadCached != null ? quadCached : quadLive);

        DebugDumpBuilder.RootDump root = DebugDumpBuilder.root("Bazaar Utils - Tax");
        root.field("Quad Taxes", "effective=%s (cached=%s, live=%s, override=%s)".formatted(
                quadEffective, quadCached, quadLive, Objects.requireNonNullElse(quadOverride, "none")));

        ProfileKey.current().ifPresent(key -> {
            TaxRate base = ProfileFlagsStorage.effectiveBazaarFlipperTier(key).getBaseTax();
            TaxRate effective = quadEffective ? base.scaled(QUAD_TAXES_MULTIPLIER) : base;

            root.field("Effective Tax", effective.format());
        });

        long lastWarnMs = LAST_TAX_WARNING_MS.get();
        root.field("Last Tax Warning", lastWarnMs <= 0L ? "never" : TimeUtil.formatTimestampWithAge(lastWarnMs));

        return root;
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
        TaxRate normalized = normalizeObserved(observed);
        var currentTier = ProfileFlagsStorage.get(key).bazaarFlipperTier();

        for (PlayerAccountUpgrades.BazaarFlipper tier : PlayerAccountUpgrades.BazaarFlipper.values()) {
            if (tier.getBaseTax().matches(normalized, TIER_MATCH_TOLERANCE)) {
                if (currentTier != tier) {
                    LOG.info("Flipper tier {} → {} (observed {}{})",
                            currentTier,
                            tier,
                            observed.format(),
                            isQuadTaxes() ? " [quad taxes /4 → " + normalized.format() + "]" : "");

                    ProfileFlagsStorage.markBazaarFlipperTier(key, tier);
                    PlayerChat.info("Bazaar Flipper tier auto-detected as %s from observed tax.".formatted(tier.name()));
                }

                return;
            }
        }

        LOG.warn("Observed tax {} (normalized {}) matches no BazaarFlipper tier — ignoring",
                observed.format(),
                normalized.format());
    }

    public static void warnTaxMisconfiguration(String context) {
        long now = System.currentTimeMillis();
        long prev = LAST_TAX_WARNING_MS.get();

        if (now - prev < TAX_WARN_COOLDOWN_MS) return;
        if (!LAST_TAX_WARNING_MS.compareAndSet(prev, now)) return;

        String msg = context + " Open any Bazaar product page with sellable items in your inventory to auto-detect your Bazaar Flipper tier.";

        LOG.warn(msg);
        PlayerChat.warn(msg);
    }
}
