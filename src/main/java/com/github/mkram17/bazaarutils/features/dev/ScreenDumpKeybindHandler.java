package com.github.mkram17.bazaarutils.features.dev;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.SellableAPI;
import com.github.mkram17.bazaarutils.data.stored.SessionDumpStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.dumps.DumpClipboard;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenKeyPressedEvent;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.function.Supplier;

@Module
public final class ScreenDumpKeybindHandler extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ScreenDumpKeybindHandler.class);
    private static final int ENVELOPE_SCHEMA_VERSION = 1;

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

    private enum DumpHotkey {
        ORDERS(
                InputConstants.KEY_F9,
                BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE),
                ORDERS_SCREEN_DUMP,
                DebugDumpTopic.SCREEN_ORDERS,
                () -> encodeVersionedJson(DebugDumpTopic.SCREEN_ORDERS, RenderedOrdersAPI.OrdersSnapshot.CODEC, RenderedOrdersAPI.captureLiveSnapshot())
        ),
        SELLABLE(
                InputConstants.KEY_F9,
                BazaarScreenMatcher.of(
                        BazaarScreenType.MAIN_PAGE,
                        BazaarScreenType.SEARCH_PAGE,
                        BazaarScreenType.PRODUCTS_CATALOG_PAGE,
                        BazaarScreenType.PRODUCT_PAGE),
                SELLABLE_SCREEN_DUMP,
                DebugDumpTopic.SCREEN_SELLABLE,
                () -> encodeVersionedJson(DebugDumpTopic.SCREEN_SELLABLE, SellableAPI.SellableSnapshot.CODEC, SellableAPI.captureLiveSnapshot())
        );

        final int key;
        final ScreenMatcher<BazaarScreenType> screens;
        final DebugToggle toggle;
        final DebugDumpTopic topic;
        final Supplier<String> jsonCapture;

        DumpHotkey(
                int key,
                ScreenMatcher<BazaarScreenType> screens,
                DebugToggle toggle,
                DebugDumpTopic topic,
                Supplier<String> jsonCapture) {
            this.key = key;
            this.screens = screens;
            this.toggle = toggle;
            this.topic = topic;
            this.jsonCapture = jsonCapture;
        }
    }

    private static <T> String encodeVersionedJson(DebugDumpTopic topic, Codec<T> codec, T value) {
        JsonElement snapshotJson = codec.encodeStart(JsonOps.INSTANCE, value)
                .getOrThrow(message -> new IllegalStateException("Failed to encode debug snapshot: " + message));

        long nowMs = System.currentTimeMillis();
        JsonObject envelope = new JsonObject();
        envelope.addProperty("schemaVersion", ENVELOPE_SCHEMA_VERSION);
        envelope.addProperty("topic", topic.key());
        envelope.addProperty("modVersion", BazaarUtils.modVersion(BazaarUtils.MOD_ID));
        envelope.addProperty("minecraftVersion", BazaarUtils.modVersion("minecraft"));
        envelope.addProperty("fabricLoaderVersion", BazaarUtils.modVersion("fabricloader"));
        envelope.addProperty("skyblockApiVersion", BazaarUtils.modVersion("skyblock-api"));
        envelope.addProperty("capturedAt", TimeUtil.formatLocalTime(nowMs));
        envelope.addProperty("capturedAtMs", nowMs);
        envelope.add("snapshot", snapshotJson);

        return PRETTY_GSON.toJson(envelope);
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onKeyPressed(ScreenKeyPressedEvent.Pre event) {
        for (DumpHotkey hotkey : DumpHotkey.values()) {
            if (event.getKey() != hotkey.key) continue;
            if (!hotkey.toggle.get()) continue;
            if (!hotkey.screens.matchesCurrent()) continue;

            try {
                String json = hotkey.jsonCapture.get();

                var stored = SessionDumpStorage.storeSnapshot(hotkey.topic.key(), hotkey.topic.key() + " JSON snapshot", json);

                DumpClipboard.copyWithFeedback(stored, json, hotkey.topic.key() + " JSON snapshot");
            } catch (Exception exception) {
                LOG.warn("Failed to capture {} JSON snapshot", hotkey.topic.key(), exception);
                PlayerChat.warn("Failed to capture " + hotkey.topic.key() + " JSON snapshot: " + exception.getMessage());
            }
            event.cancel();
            return;
        }
    }
}
