package com.github.mkram17.bazaarutils.features.gui.overlays;

import com.github.mkram17.bazaarutils.config.features.gui.OverlaysConfig;
import com.github.mkram17.bazaarutils.core.ToggleableFeature;
import com.github.mkram17.bazaarutils.core.compat.CompatRegistry;
import com.github.mkram17.bazaarutils.core.compat.interfaces.ContainerTopClearanceCompat;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.lifecycle.OnRegisterHudWidgets;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.stored.BazaarLimitsStorage;
import com.github.mkram17.bazaarutils.utils.NumberScale;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.TextAlignment;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.TextDisplayWidget;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.WidgetManager;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Estimates limits from locally observed transactions per profile; no server history is fetched. */
@NullMarked
@BazaarUtilsModule
public class BazaarLimitsVisualizer implements ToggleableFeature, OnModuleInit, OnRegisterHudWidgets {
    private static final double COIN_LIMIT = 15_000_000_000d;
    private static final int TEXT_HEIGHT = 8;
    private static final int LINE_GAP = 4;
    private static final int OVERLAY_WIDTH = 116;
    private static final int OVERLAY_HEIGHT = TEXT_HEIGHT * 2 + LINE_GAP;

    private final CompatRegistry compatRegistry;

    public BazaarLimitsVisualizer(CompatRegistry compatRegistry) {
        this.compatRegistry = compatRegistry;
    }

    @Override
    public boolean isEnabled() {
        return OverlaysConfig.BAZAAR_LIMITS_VISUALIZER_TOGGLE;
    }

    @Override
    public void onModuleInit() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!ScreenManager.getInstance().isCurrent(BazaarScreenType.values())) {
                return;
            }

            BazaarLimitsVisualizer.removeOldEntries();
        });
    }

    @Override
    public List<? extends AbstractWidget> createWidgets() {
        if (!this.isEnabled()) {
            return Collections.emptyList();
        }

        var dimensions = WidgetManager.getScreenDimensions(BazaarScreenType.MAIN_PAGE);
        if (dimensions.isEmpty()) return Collections.emptyList();

        int spacing = compatRegistry.all(ContainerTopClearanceCompat.class).stream()
                .mapToInt(ContainerTopClearanceCompat::topClearancePixels)
                .max()
                .orElse(ContainerTopClearanceCompat.DEFAULT_CLEARANCE_PX);

        return List.of(
                createLimitWidget(dimensions.get(), spacing),
                createTimeUntilResetWidget(dimensions.get(), spacing)
        );
    }

    public static void resetLimits() {
        BazaarLimitsStorage.INSTANCE.replaceIfChanged(limits -> limits.isEmpty() ? limits : new ArrayList<>());
    }

    /**
     * Limits are stored per profile and are only loaded once a profile is known, so this returns an
     * empty list until then rather than {@code null}. Use {@link BazaarLimitsStorage#INSTANCE} directly
     * (via {@code replace} / {@code replaceIfChanged}) when the list needs to be modified.
     */
    public static List<OrderLimitEntry> limits() {
        List<OrderLimitEntry> limits = BazaarLimitsStorage.INSTANCE.get();

        return limits != null ? limits : List.of();
    }

    public static void addOrderToLimit(double price) {
        if (price > Integer.MAX_VALUE) {
            price = Integer.MAX_VALUE;
        }

        double cappedPrice = price;

        BazaarLimitsStorage.INSTANCE.replace(limits -> {
            List<OrderLimitEntry> next = new ArrayList<>(limits.size() + 1);
            next.addAll(limits);
            next.add(new OrderLimitEntry(cappedPrice, ZonedDateTime.now()));

            return next;
        });
    }

    public static void removeOldEntries() {
        BazaarLimitsStorage.INSTANCE.replaceIfChanged(limits -> {
            ZonedDateTime lastReset = TimeUtil.lastBazaarLimitReset();
            List<OrderLimitEntry> next = limits.stream()
                    .filter(entry -> !entry.time().isBefore(lastReset))
                    .toList();

            return next.size() == limits.size() ? limits : new ArrayList<>(next);
        });
    }

    private static TextDisplayWidget createLimitWidget(WidgetManager.ScreenWidgetDimensions dimensions, int spacing) {
        double ordered = BazaarLimitsVisualizer.getTotalOrderedCoins();
        String current = NumberScale.formatFixed(ordered, 2, NumberScale.MILLION);
        String max = NumberScale.formatFixed(BazaarLimitsVisualizer.COIN_LIMIT, 2, NumberScale.MILLION);

        ChatFormatting color = (ordered >= BazaarLimitsVisualizer.COIN_LIMIT) ? ChatFormatting.RED : ChatFormatting.GREEN;
        Component message = Component.literal("Bazaar Order Limit: ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(current).withStyle(color))
                .append(Component.literal(" / " + max).withStyle(ChatFormatting.GRAY));

        int x = dimensions.x();
        int y = dimensions.y() - spacing - OVERLAY_HEIGHT;

        return new TextDisplayWidget(x, y, OVERLAY_WIDTH, TEXT_HEIGHT, message, TextAlignment.LEFT);
    }

    private static TextDisplayWidget createTimeUntilResetWidget(WidgetManager.ScreenWidgetDimensions dimensions, int spacing) {
        ZonedDateTime nextReset = TimeUtil.getNextBazaarLimitReset();
        Duration duration = Duration.between(ZonedDateTime.now(), nextReset);

        long hours = duration.toHours();
        long minutes = duration.toMinutesPart();

        ChatFormatting urgencyColor = (hours < 1) ? ChatFormatting.RED : (hours < 10 ? ChatFormatting.YELLOW : ChatFormatting.GRAY);

        String timeLabel = String.format("%dh %dm", hours, minutes);
        Component timeText = Component.literal("Until Reset: ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(timeLabel).withStyle(urgencyColor));

        int x = dimensions.x();
        int y = dimensions.y() - spacing - OVERLAY_HEIGHT + TEXT_HEIGHT + LINE_GAP;

        return new TextDisplayWidget(x, y, OVERLAY_WIDTH, TEXT_HEIGHT, timeText, TextAlignment.LEFT);
    }

    private static double getTotalOrderedCoins() {
        return limits()
                .stream()
                .mapToDouble(OrderLimitEntry::price)
                .sum();
    }

    @GenerateCodec
    public record OrderLimitEntry(double price, ZonedDateTime time) {}
}
