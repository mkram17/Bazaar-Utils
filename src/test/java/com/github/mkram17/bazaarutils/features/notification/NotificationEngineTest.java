package com.github.mkram17.bazaarutils.features.notification;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationHandler;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.NotificationAssertions;
import com.github.mkram17.bazaarutils.testsupport.config.features.notification.NotificationsConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.conversions.BazaarConversionsFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.features.notification.NotificationEngineFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientReflection;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerControllerFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.NotificationFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.BazaarChatCommand;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationArtifact;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBatchBuffer;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBus;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationCondition;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationRoute;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationSubject;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("NotificationEngine")
class NotificationEngineTest {
    private static final String START_ISO = "2026-12-13T10:00:00Z";
    private static final long BASE_TIME_MS = 1_000_000_000L;

    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @RegisterExtension
    final ProfileSessionFixture profile = ProfileSessionFixture.extension();

    @RegisterExtension
    final NotificationsConfigFixture config = NotificationsConfigFixture.extension();

    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    @RegisterExtension
    final PlayerControllerFixture playerController = PlayerControllerFixture.extension();

    @RegisterExtension
    final NotificationEngineFixture engineFixture = NotificationEngineFixture.extension();

    @RegisterExtension
    final BazaarConversionsFixture conversions = BazaarConversionsFixture.extension();

    private MutableClock clock;
    private NotificationEngine.State state;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void setUpEngineState() {
        clock = MutableClock.utc(START_ISO);
        state = new NotificationEngine.State(clock, List.of(
                new NotificationBus.ToastBus(),
                new NotificationBus.ChatBus(),
                new NotificationBus.SoundBus(),
                new NotificationBus.OsBus(),
                new NotificationBus.AutoCommandBus()));
        engineFixture.delegateTo(state);
        eventBus.register(new NotificationEngine(state));
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("skips submission when NOTIFICATIONS_TOGGLE is false or enabledBuses is empty")
    void gatesSubmissionOnToggleAndBuses() {
        NotificationRoute chatRoute = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.immediate())
                .enableBus(NotificationBusType.CHAT)
                .build();
        NotificationRoute emptyRoute = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.immediate())
                .build();

        config.setEnabled(false);
        state.submit(testSubject("off"), chatRoute, chatRenderer("off"));

        config.setEnabled(true);
        state.submit(testSubject("empty"), emptyRoute, chatRenderer("empty"));

        playerChat.assertNoInfo();
        playerChat.assertNoErrors();
    }

    @Test
    @DisplayName("buffers windowed notifications, reports them in dumpEntry, and flushes on ProfileChangeEvent without duplicate-bus errors")
    void buffersReportsInDumpAndFlushesOnProfileChange() {
        config.setEnabled(true);
        NotificationRoute windowedRoute = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(30), Duration.ofSeconds(60), 10))
                .enableBus(NotificationBusType.CHAT)
                .build();

        state.submit(testSubject("swap-flush"), windowedRoute, chatRenderer("flushed"));
        playerChat.assertNoInfo();

        DebugDumpEntry entry = state.dumpEntry();
        DebugDumps dumps = new DebugDumps(List.of(entry));
        DebugDocument activeDoc = dumps.build(entry);
        NotificationAssertions.assertDumpContains(
                activeDoc.toPlainBody(),
                "Buses:",
                "Active Windows: 1",
                "Totals: dispatched=0, delivered=0, skipped=0, failed=0, admissionSkipped=0",
                "Active Batch Windows",
                "order.outbid(swap-flush"
        );

        eventBus.post(new ProfileChangeEvent("NewProfile"));

        assertEquals(1, playerChat.infoMessages().size());
        assertEquals("flushed:1", playerChat.infoMessages().getFirst().text());

        DebugDocument afterFlushDoc = dumps.build(entry);
        NotificationAssertions.assertDumpContains(
                afterFlushDoc.toPlainBody(),
                "Recent Dispatches (newest -> oldest)",
                "flushReason: forced"
        );
        playerChat.assertNoErrors();
    }

    @Test
    @DisplayName("dumpEntry omits Recent Admission Skips when empty and includes it when populated")
    void dumpEntryReflectsAdmissionSkips() {
        NotificationEngine.State emptyState = new NotificationEngine.State(clock, List.of());
        String emptyDump = new DebugDumps(List.of(emptyState.dumpEntry())).build(emptyState.dumpEntry()).toPlainBody();
        assertFalse(emptyDump.contains("Recent Admission Skips"), emptyDump);

        NotificationRoute gatedRoute = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(5), 5))
                .enableBus(NotificationBusType.CHAT)
                .routeCondition(NotificationCondition.of("OrdersClosed", () -> false))
                .build();
        state.buffer().submit(testSubject("k-skip"), gatedRoute, chatRenderer("skip"));

        String populatedDump = new DebugDumps(List.of(state.dumpEntry())).build(state.dumpEntry()).toPlainBody();
        assertTrue(populatedDump.contains("Recent Admission Skips (newest -> oldest)"), populatedDump);
        assertTrue(populatedDump.contains("condition: OrdersClosed"), populatedDump);
    }

    @Test
    @DisplayName("drains expired windows via MutableClock and drops pending windows on clear")
    void drainsExpiredAndClearsDeterministically() {
        config.setEnabled(true);
        NotificationRoute route = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(2), Duration.ofSeconds(5), 10))
                .enableBus(NotificationBusType.CHAT)
                .build();

        state.submit(testSubject("win"), route, chatRenderer("win"));
        clock.advance(Duration.ofSeconds(2));
        state.drainExpired();
        assertEquals(1, playerChat.infoMessages().size());
        assertEquals("win:1", playerChat.infoMessages().getFirst().text());

        state.submit(testSubject("drop"), route, chatRenderer("drop"));
        assertEquals(1, state.buffer().pendingWindowCount());
        state.clear();
        assertEquals(0, state.buffer().pendingWindowCount());
        assertEquals(1, playerChat.infoMessages().size());
    }

    @Test
    @DisplayName("queues submit, evict, and flushAll onto client.execute in FIFO order when called off the client thread")
    void queuesOffThreadWorkOntoClientExecutor() {
        config.setEnabled(true);
        ArrayDeque<Runnable> queued = new ArrayDeque<>();
        var mc = profile.minecraftClient();
        Mockito.lenient().when(mc.isSameThread()).thenReturn(false);
        Mockito.lenient().doAnswer(invocation -> {
            queued.add(invocation.getArgument(0, Runnable.class));
            return null;
        }).when(mc).execute(Mockito.any(Runnable.class));

        NotificationRoute immediate = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.immediate())
                .enableBus(NotificationBusType.CHAT)
                .build();
        NotificationRoute windowed = NotificationRoute.builder(OrderNotificationTopic.OUTBID)
                .batchPolicy(NotificationRoute.BatchPolicy.windowed(Duration.ofSeconds(30), Duration.ofSeconds(60), 10))
                .enableBus(NotificationBusType.CHAT)
                .build();

        state.submit(testSubject("imm"), immediate, chatRenderer("imm"));
        assertEquals(1, queued.size());
        playerChat.assertNoInfo();

        NotificationFixtures.TestSubject evictable = NotificationFixtures.subject(OrderNotificationTopic.OUTBID)
                .batchKey("evict-key").entityKey("e1").profile(profile.requireActiveProfile()).build();
        state.submit(evictable, windowed, chatRenderer("evicted"));
        state.evict(NotificationFixtures.TestSubject.class, "e1", topic -> true);
        state.submit(testSubject("win"), windowed, chatRenderer("win"));
        state.flushAll();
        assertEquals(5, queued.size());
        playerChat.assertNoInfo();

        while (!queued.isEmpty()) {
            queued.removeFirst().run();
        }

        assertEquals(2, playerChat.infoMessages().size());
        assertEquals("imm:1", playerChat.infoMessages().get(0).text());
        assertEquals("win:1", playerChat.infoMessages().get(1).text());
    }

    @Test
    @DisplayName("delivers UserOrderEvent.Filled end-to-end across handler, engine, renderer, and built-in buses")
    void verticalSliceOrderEventToBuiltInBuses() {
        conversions.seedDefaults(Map.of("ENCHANTED_DIAMOND", "Enchanted Diamond"));
        MinecraftClientReflection.setClientGui(profile.minecraftClient(), Mockito.mock(Gui.class));
        profile.setLocalPlayer(Mockito.mock(LocalPlayer.class));
        profile.minecraftClient().level = Mockito.mock(ClientLevel.class);

        config.setEnabled(true)
                .setOrderNotificationsEnabled(true)
                .setBatching(false)
                .setOrderRules(NotificationFixtures.orderRule()
                        .topics(OrderNotificationTopic.FILLED)
                        .channels(
                                NotificationBusType.TOAST,
                                NotificationBusType.CHAT,
                                NotificationBusType.SOUND,
                                NotificationBusType.COMMAND
                        )
                        .clickCommand(BazaarChatCommand.SEARCH_ITEM)
                        .autoCommand(BazaarChatCommand.OPEN_ORDERS)
                        .sound("minecraft:entity.experience_orb.pickup", 0.7f, 1.1f)
                        .build());

        eventBus.register(new OrderNotificationHandler());
        ProfileKey key = profile.requireActiveProfile();
        var filled = OrderFixtures.buy("ENCHANTED_DIAMOND").price(1250.0).amount(64).placedAt(BASE_TIME_MS).filledAt(BASE_TIME_MS + 10).build();

        eventBus.post(new UserOrderEvent.Filled(filled, key));

        assertEquals(1, playerChat.infoMessages().size());
        var chatComponent = playerChat.infoMessages().getFirst().component();
        assertNotNull(chatComponent);
        assertTrue(chatComponent.getString().contains("Filled! Your Buy Order was completely filled — 64× Enchanted Diamond @ 1,250.0"));
        NotificationAssertions.assertClickableCommand(chatComponent, "/bz Enchanted Diamond");

        assertEquals(1, playerController.playedSoundHolders().size());
        assertEquals(List.of("managebazaarorders"), playerController.commands());
        assertEquals(1, playerController.shownToasts().size());
        assertFalse(
                playerController.shownToasts().getFirst().playVanillaSound(),
                "SoundBus delivery must suppress vanilla toast sound end-to-end"
        );
        playerChat.assertNoErrors();
    }

    @Test
    @DisplayName("supersedes buffered PartiallyFilled when Filled arrives for the same order within the debounce window")
    void verticalSlicePartiallyFilledSupersededByFilledWithinWindow() {
        conversions.seedDefaults(Map.of("ENCHANTED_DIAMOND", "Enchanted Diamond"));
        MinecraftClientReflection.setClientGui(profile.minecraftClient(), Mockito.mock(Gui.class));
        profile.setLocalPlayer(Mockito.mock(LocalPlayer.class));
        profile.minecraftClient().level = Mockito.mock(ClientLevel.class);

        config.setEnabled(true)
                .setOrderNotificationsEnabled(true)
                .setBatching(true)
                .setOrderRules(NotificationFixtures.orderRule()
                        .topics(OrderNotificationTopic.PARTIALLY_FILLED, OrderNotificationTopic.FILLED)
                        .channels(NotificationBusType.CHAT)
                        .build());

        eventBus.register(new OrderNotificationHandler());
        ProfileKey key = profile.requireActiveProfile();
        var partial = OrderFixtures.buy("ENCHANTED_DIAMOND")
                .price(1250.0).amount(64).partiallyFilled(32, BASE_TIME_MS + 5).placedAt(BASE_TIME_MS).build();
        var filled = OrderFixtures.buy("ENCHANTED_DIAMOND")
                .id(partial.id()).price(1250.0).amount(64).placedAt(BASE_TIME_MS).filledAt(BASE_TIME_MS + 10).build();

        eventBus.post(new UserOrderEvent.PartiallyFilled(partial, 32, key));
        eventBus.post(new UserOrderEvent.Filled(filled, key));

        clock.advance(Duration.ofSeconds(10));
        state.drainExpired();

        assertEquals(1, playerChat.infoMessages().size());
        assertTrue(playerChat.infoMessages().getFirst().text().startsWith("Filled! "));
        playerChat.assertNoErrors();
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private NotificationSubject testSubject(String key) {
        return NotificationFixtures.subject(OrderNotificationTopic.OUTBID)
                .batchKey(key)
                .profile(profile.requireActiveProfile())
                .label("engine-subject(" + key + ")")
                .build();
    }

    private static NotificationBatchBuffer.Renderer<NotificationSubject> chatRenderer(String text) {
        return (subjects, route) -> NotificationArtifact.builder(subjects.getLast(), subjects.size())
                .put(new BusPayload.Chat(Component.literal(text + ":" + subjects.size())))
                .build();
    }
}
