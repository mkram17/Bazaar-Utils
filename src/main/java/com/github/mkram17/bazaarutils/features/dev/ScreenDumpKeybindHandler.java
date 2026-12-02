package com.github.mkram17.bazaarutils.features.dev;

import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.SellableAPI;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenKeyPressedEvent;
import tech.thatgravyboat.skyblockapi.helpers.McClient;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.function.Supplier;

@Module
public final class ScreenDumpKeybindHandler extends BUListener {
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().create();

    @DeveloperTool
    public static final DebugToggle ORDERS_SCREEN_DUMP = DeveloperTools.toggle(
            "dumps/orders_screen",
            "Enables pressing F9 on the Orders screen to copy a JSON snapshot to the clipboard."
    );

    @DeveloperTool
    public static final DebugToggle SELLABLE_SCREEN_DUMP = DeveloperTools.toggle(
            "dumps/sellable_screen",
            "Enables pressing F9 on Sellable screens to copy a JSON snapshot to the clipboard."
    );

    public static boolean isOrdersScreenDumpEnabled() {
        return ORDERS_SCREEN_DUMP.get();
    }

    public static boolean isSellableScreenDumpEnabled() {
        return SELLABLE_SCREEN_DUMP.get();
    }

    private enum DumpHotkey {
        ORDERS(
                InputConstants.KEY_F9,
                BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE),
                ORDERS_SCREEN_DUMP,
                "screen:orders",
                () -> encodePrettyJson(RenderedOrdersAPI.OrdersSnapshot.CODEC, RenderedOrdersAPI.captureLiveSnapshot())
        ),
        SELLABLE(
                InputConstants.KEY_F9,
                BazaarScreenMatcher.of(
                        BazaarScreenType.MAIN_PAGE,
                        BazaarScreenType.SEARCH_PAGE,
                        BazaarScreenType.PRODUCTS_CATALOG_PAGE,
                        BazaarScreenType.PRODUCT_PAGE),
                SELLABLE_SCREEN_DUMP,
                "screen:sellable",
                () -> encodePrettyJson(SellableAPI.SellableSnapshot.CODEC, SellableAPI.captureLiveSnapshot())
        );

        final int key;
        final ScreenMatcher<BazaarScreenType> screens;
        final DebugToggle toggle;
        final String label;
        final Supplier<String> jsonCapture;

        DumpHotkey(
                int key,
                ScreenMatcher<BazaarScreenType> screens,
                DebugToggle toggle,
                String label,
                Supplier<String> jsonCapture) {
            this.key = key;
            this.screens = screens;
            this.toggle = toggle;
            this.label = label;
            this.jsonCapture = jsonCapture;
        }
    }

    private static <T> String encodePrettyJson(Codec<T> codec, T value) {
        JsonElement json = codec.encodeStart(JsonOps.INSTANCE, value)
                .getOrThrow(msg -> new IllegalStateException("Failed to encode debug snapshot: " + msg));
        return PRETTY_GSON.toJson(json);
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onKeyPressed(ScreenKeyPressedEvent.Pre event) {
        for (DumpHotkey hotkey : DumpHotkey.values()) {
            if (event.getKey() != hotkey.key) continue;
            if (!hotkey.toggle.get()) continue;
            if (!hotkey.screens.matchesCurrent()) continue;

            try {
                McClient.INSTANCE.setClipboard(hotkey.jsonCapture.get());
                PlayerChat.info("Copied " + hotkey.label + " JSON snapshot to clipboard.");
            } catch (Exception exception) {
                PlayerChat.warn("Failed to capture " + hotkey.label + " JSON snapshot: " + exception.getMessage());
            }
            event.cancel();
            return;
        }
    }
}
