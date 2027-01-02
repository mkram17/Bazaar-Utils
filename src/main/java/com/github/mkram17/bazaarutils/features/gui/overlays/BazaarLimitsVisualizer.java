package com.github.mkram17.bazaarutils.features.gui.overlays;

import com.github.mkram17.bazaarutils.config.features.gui.OverlaysConfig;
import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.ToggleableFeature;
import com.github.mkram17.bazaarutils.core.compat.CompatRegistry;
import com.github.mkram17.bazaarutils.core.compat.interfaces.ContainerTopClearanceCompat;
import com.github.mkram17.bazaarutils.core.lifecycle.OnRegisterHudWidgets;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityFold;
import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.data.stored.BazaarActivityStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.NumberScale;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.TextAlignment;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.TextDisplayWidget;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.WidgetManager;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/** Displays daily Bazaar order-limit usage derived from {@link BazaarActivityStorage}. */
@NullMarked
@BazaarUtilsModule
public final class BazaarLimitsVisualizer implements ToggleableFeature, OnRegisterHudWidgets {
    public static final double COIN_LIMIT = 15_000_000_000d;
    public static final double MAX_PER_TRANSACTION_COINS = Integer.MAX_VALUE;

    /** Single-pass reduction of personal daily limit usage, excluding co-op peer orders. */
    public static final BazaarActivityFold<Double> DAILY_LIMIT_FOLD =
            BazaarActivityFold.summingDouble(BazaarLimitsVisualizer::limitContribution);

    private static final int TEXT_HEIGHT = 8;
    private static final int LINE_GAP = 4;
    private static final int OVERLAY_WIDTH = 116;
    private static final int OVERLAY_HEIGHT = TEXT_HEIGHT * 2 + LINE_GAP;

    private final CompatRegistry compatRegistry;
    private final Clock clock;

    public BazaarLimitsVisualizer(CompatRegistry compatRegistry) {
        this(compatRegistry, Clock.systemUTC());
    }

    BazaarLimitsVisualizer(CompatRegistry compatRegistry, Clock clock) {
        this.compatRegistry = compatRegistry;
        this.clock = clock;
    }

    @Override
    public boolean isEnabled() {
        return OverlaysConfig.BAZAAR_LIMITS_VISUALIZER_TOGGLE;
    }

    @Override
    public List<? extends AbstractWidget> createWidgets() {
        if (!isEnabled()) return Collections.emptyList();

        var dimensions = WidgetManager.getScreenDimensions(BazaarScreenType.MAIN_PAGE);
        if (dimensions.isEmpty()) return Collections.emptyList();

        int spacing = compatRegistry.all(ContainerTopClearanceCompat.class).stream()
                .mapToInt(ContainerTopClearanceCompat::topClearancePixels)
                .max()
                .orElse(ContainerTopClearanceCompat.DEFAULT_CLEARANCE_PX);

        WidgetManager.ScreenWidgetDimensions bounds = dimensions.get();
        Supplier<LimitSnapshot> liveSnapshot = BazaarActivityStorage.generation()
                .and(Generation.ofValue(() -> ProfileKey.current().orElse(null)))
                .and(() -> clock.instant().getEpochSecond() / 60L)
                .memoize(() -> snapshot(
                        ProfileKey.current().orElse(null),
                        ZonedDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
                ));

        return List.of(
                createLimitWidget(bounds, spacing, Generation.ofIdentity(liveSnapshot).memoize(() -> formatLimitText(liveSnapshot.get()))),
                createTimeUntilResetWidget(bounds, spacing, Generation.ofIdentity(liveSnapshot).memoize(() -> formatResetText(liveSnapshot.get())))
        );
    }

    LimitSnapshot snapshot(@Nullable ProfileKey profileKey, ZonedDateTime now) {
        double usedCoins = profileKey != null
                ? DAILY_LIMIT_FOLD.apply(BazaarActivityStorage.peekWithinCurrentMarketDay(profileKey, now.toInstant()))
                : 0.0;
        return buildSnapshot(usedCoins, now);
    }

    private static LimitSnapshot buildSnapshot(double usedCoins, ZonedDateTime now) {
        Duration timeUntilReset = Duration.between(now, TimeUtil.getNextBazaarLimitReset(now.toInstant()));
        if (timeUntilReset.isNegative()) {
            timeUntilReset = Duration.ZERO;
        }

        return new LimitSnapshot(usedCoins, COIN_LIMIT, timeUntilReset);
    }

    private static double limitContribution(BazaarActivityRecord record) {
        return switch (record) {
            case BazaarActivityRecord.OrderActivity order -> order.isPersonal()
                    ? Math.min(order.notionalCoins().orElse(0.0), MAX_PER_TRANSACTION_COINS)
                    : 0.0;
            case BazaarActivityRecord.InstantDealActivity deal ->
                    Math.min(deal.grossCoins(), MAX_PER_TRANSACTION_COINS);
        };
    }

    private static Component formatLimitText(LimitSnapshot snapshot) {
        String current = NumberScale.formatFixed(snapshot.usedCoins(), 2, NumberScale.MILLION);
        String max = NumberScale.formatFixed(snapshot.limitCoins(), 2, NumberScale.MILLION);

        return Component.literal("Bazaar Order Limit: ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(current).withStyle(snapshot.limitColor()))
                .append(Component.literal(" / " + max).withStyle(ChatFormatting.GRAY));
    }

    private static Component formatResetText(LimitSnapshot snapshot) {
        return Component.literal("Until Reset: ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(snapshot.formattedTimeUntilReset()).withStyle(snapshot.resetUrgencyColor()));
    }

    private static TextDisplayWidget createLimitWidget(
            WidgetManager.ScreenWidgetDimensions dimensions,
            int spacing,
            Supplier<Component> message
    ) {
        int x = dimensions.x();
        int y = dimensions.y() - spacing - OVERLAY_HEIGHT;

        return new TextDisplayWidget(x, y, OVERLAY_WIDTH, TEXT_HEIGHT, message, TextAlignment.LEFT);
    }

    private static TextDisplayWidget createTimeUntilResetWidget(
            WidgetManager.ScreenWidgetDimensions dimensions,
            int spacing,
            Supplier<Component> timeText
    ) {
        int x = dimensions.x();
        int y = dimensions.y() - spacing - OVERLAY_HEIGHT + TEXT_HEIGHT + LINE_GAP;

        return new TextDisplayWidget(x, y, OVERLAY_WIDTH, TEXT_HEIGHT, timeText, TextAlignment.LEFT);
    }

    record LimitSnapshot(double usedCoins, double limitCoins, Duration timeUntilReset) {
        boolean isAtLimit() {
            return usedCoins >= limitCoins;
        }

        double remainingCoins() {
            return Math.max(0.0, limitCoins - usedCoins);
        }

        ChatFormatting limitColor() {
            return isAtLimit() ? ChatFormatting.RED : ChatFormatting.GREEN;
        }

        ChatFormatting resetUrgencyColor() {
            long hours = timeUntilReset.toHours();
            if (hours < 1) return ChatFormatting.RED;
            if (hours < 10) return ChatFormatting.YELLOW;

            return ChatFormatting.GRAY;
        }

        String formattedTimeUntilReset() {
            return String.format("%dh %dm", timeUntilReset.toHours(), timeUntilReset.toMinutesPart());
        }
    }
}
