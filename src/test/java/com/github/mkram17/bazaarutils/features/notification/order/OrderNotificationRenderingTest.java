package com.github.mkram17.bazaarutils.features.notification.order;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.features.notification.OrderNotificationRule;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.NotificationAssertions;
import com.github.mkram17.bazaarutils.testsupport.config.features.notification.NotificationsConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.NotificationFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.BazaarChatCommand;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastCue;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastIcon;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastProgress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastTheme;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationArtifact;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationCondition;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationRoute;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("Order notification subjects, toasts, and rendering")
class OrderNotificationRenderingTest {
    private static final long BASE_TIME_MS = 1_000_000_000L;

    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final ProfileSessionFixture profile = ProfileSessionFixture.extension();

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final NotificationsConfigFixture config = NotificationsConfigFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void seedConversions() {
        BazaarConversionsTestBridge.seedDefaults(Map.of(
                "ENCHANTED_DIAMOND", "Enchanted Diamond",
                "BOOSTER_COOKIE", "Booster Cookie"
        ));
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("OrderNotificationSubject")
    class SubjectContracts {
        @Test
        @DisplayName("scopes batchKey by profile, productId, and side and exposes order.id() as entityKey")
        void batchKeyIsolatesProfileProductAndSide() {
            ProfileKey main = profile.requireActiveProfile();
            ProfileKey alt = RequestFixtures.profile("AltProfile");

            Order buyA = OrderFixtures.buyOrder("ENCHANTED_DIAMOND", 1200.5, 64, BASE_TIME_MS);
            Order buyA2 = OrderFixtures.buyOrder("ENCHANTED_DIAMOND", 1201.0, 32, BASE_TIME_MS);
            Order sellA = OrderFixtures.sellOrder("ENCHANTED_DIAMOND", 1200.5, 64, BASE_TIME_MS);
            Order buyB = OrderFixtures.buyOrder("BOOSTER_COOKIE", 10_000_000.0, 1, BASE_TIME_MS);

            OrderNotificationSubject base = NotificationFixtures.orderSubject(buyA)
                    .topic(OrderNotificationTopic.OUTBID).profile(main).build();
            assertEquals(Optional.of(buyA.id()), base.entityKey());
            assertEquals(base.batchKey(), NotificationFixtures.orderSubject(buyA2)
                    .topic(OrderNotificationTopic.OUTBID).profile(main).build().batchKey());
            assertEquals(base.batchKey(), NotificationFixtures.orderSubject(buyA)
                    .topic(OrderNotificationTopic.MATCHED).profile(main).build().batchKey());
            assertNotEquals(base.batchKey(), NotificationFixtures.orderSubject(buyA)
                    .topic(OrderNotificationTopic.OUTBID).profile(alt).build().batchKey());
            assertNotEquals(base.batchKey(), NotificationFixtures.orderSubject(buyB)
                    .topic(OrderNotificationTopic.OUTBID).profile(main).build().batchKey());
            assertNotEquals(base.batchKey(), NotificationFixtures.orderSubject(sellA)
                    .topic(OrderNotificationTopic.OUTBID).profile(main).build().batchKey());
        }

        @Test
        @DisplayName("coalesceWith sums filledDelta for consecutive PARTIALLY_FILLED and replaces otherwise")
        void coalesceWithSumsPartialFillsAndReplacesOtherTopics() {
            ProfileKey main = profile.requireActiveProfile();
            Order first = OrderFixtures.buy("ENCHANTED_DIAMOND").price(100.0).amount(100).partiallyFilled(15, BASE_TIME_MS + 1).placedAt(BASE_TIME_MS).build();
            Order second = OrderFixtures.buy("ENCHANTED_DIAMOND").price(100.0).amount(100).partiallyFilled(40, BASE_TIME_MS + 2).placedAt(BASE_TIME_MS).build();

            OrderNotificationSubject pf1 = NotificationFixtures.orderSubject(first)
                    .topic(OrderNotificationTopic.PARTIALLY_FILLED).profile(main).filledDelta(15).build();
            OrderNotificationSubject pf2 = NotificationFixtures.orderSubject(second)
                    .topic(OrderNotificationTopic.PARTIALLY_FILLED).profile(main).filledDelta(25).build();
            OrderNotificationSubject coalesced = assertInstanceOf(OrderNotificationSubject.class, pf1.coalesceWith(pf2));
            assertEquals(40, coalesced.filledDelta());
            assertSame(second, coalesced.order());

            OrderNotificationSubject outbid1 = NotificationFixtures.orderSubject(first)
                    .topic(OrderNotificationTopic.OUTBID).profile(main).build();
            OrderNotificationSubject outbid2 = NotificationFixtures.orderSubject(second)
                    .topic(OrderNotificationTopic.OUTBID).profile(main).build();
            assertSame(outbid2, outbid1.coalesceWith(outbid2));
        }

        @Test
        @DisplayName("OrderNotificationTopic.supersedes enforces position mutual exclusion and terminal open-order eviction")
        void topicSupersedesMatrix() {
            assertTrue(OrderNotificationTopic.COMPETITIVE.supersedes(OrderNotificationTopic.OUTBID));
            assertTrue(OrderNotificationTopic.COMPETITIVE.supersedes(OrderNotificationTopic.MATCHED));
            assertFalse(OrderNotificationTopic.COMPETITIVE.supersedes(OrderNotificationTopic.COMPETITIVE));
            assertFalse(OrderNotificationTopic.OUTBID.supersedes(OrderNotificationTopic.PARTIALLY_FILLED));
            assertFalse(OrderNotificationTopic.PARTIALLY_FILLED.supersedes(OrderNotificationTopic.OUTBID));

            for (OrderNotificationTopic terminal : List.of(OrderNotificationTopic.FILLED, OrderNotificationTopic.EXPIRED)) {
                assertTrue(terminal.supersedes(OrderNotificationTopic.COMPETITIVE));
                assertTrue(terminal.supersedes(OrderNotificationTopic.MATCHED));
                assertTrue(terminal.supersedes(OrderNotificationTopic.OUTBID));
                assertTrue(terminal.supersedes(OrderNotificationTopic.PARTIALLY_FILLED));
                assertFalse(terminal.supersedes(OrderNotificationTopic.FILLED));
                assertFalse(terminal.supersedes(OrderNotificationTopic.EXPIRED));
            }
        }

        @Test
        @DisplayName("resolves productDisplayName from conversions and falls back to productId")
        void resolvesDisplayNameWithFallback() {
            ProfileKey main = profile.requireActiveProfile();
            Order known = OrderFixtures.buyOrder("ENCHANTED_DIAMOND", 1000.0, 10, BASE_TIME_MS);
            Order unknown = OrderFixtures.buyOrder("MYSTERY_ITEM", 1000.0, 10, BASE_TIME_MS);

            assertEquals("Enchanted Diamond", NotificationFixtures.orderSubject(known)
                    .topic(OrderNotificationTopic.FILLED).profile(main).build().productDisplayName());
            assertEquals("MYSTERY_ITEM", NotificationFixtures.orderSubject(unknown)
                    .topic(OrderNotificationTopic.FILLED).profile(main).build().productDisplayName());
        }
    }

    @Nested
    @DisplayName("OrderToastHolder")
    class ToastHolders {
        @Test
        @DisplayName("accumulates distinct order UUIDs across multi-chunk bursts idempotently and rejects foreign holders")
        void coalescesMultiChunkBurstIdempotently() {
            ProfileKey main = profile.requireActiveProfile();
            List<Order> orders = IntStream.range(0, 28)
                    .mapToObj(index -> OrderFixtures.buyOrder("ENCHANTED_DIAMOND", 1200.0 + index, 64, BASE_TIME_MS + index))
                    .toList();

            OrderToastHolder accumulator = null;
            int[] expectedCounts = {8, 16, 24, 28};
            int chunkIdx = 0;
            for (int start = 0; start < orders.size(); start += 8) {
                int end = Math.min(orders.size(), start + 8);
                Set<UUID> chunkIds = new LinkedHashSet<>();
                for (int i = start; i < end; i++) {
                    chunkIds.add(orders.get(i).id());
                }
                OrderToastHolder incoming = new OrderToastHolder(
                        NotificationFixtures.orderSubject(orders.get(end - 1))
                                .topic(OrderNotificationTopic.OUTBID)
                                .profile(main)
                                .build(),
                        chunkIds,
                        Duration.ofSeconds(5),
                        chunkIdx % 2 == 0,
                        () -> true
                );
                if (accumulator == null) {
                    accumulator = incoming;
                } else {
                    accumulator = assertInstanceOf(OrderToastHolder.class, accumulator.merge(incoming).orElseThrow());
                }
                assertEquals(expectedCounts[chunkIdx], accumulator.distinctOrderCount());
                chunkIdx++;
            }

            assertNotNull(accumulator);
            assertEquals("Outbid (28 Buy Orders)", accumulator.getTitle().getString());
            assertEquals("Enchanted Diamond", accumulator.getBody().orElseThrow().getString());
            assertTrue(accumulator.merge(ToastCue.of(Component.literal("Other"), null)).isEmpty());

            // Re-merging an already seen UUID stays idempotent at 28 distinct orders.
            OrderToastHolder duplicate = new OrderToastHolder(
                    NotificationFixtures.orderSubject(orders.getLast())
                            .topic(OrderNotificationTopic.OUTBID)
                            .profile(main)
                            .build(),
                    Set.of(orders.getFirst().id()),
                    Duration.ofSeconds(4),
                    false,
                    () -> true
            );
            OrderToastHolder remerged = assertInstanceOf(OrderToastHolder.class, accumulator.merge(duplicate).orElseThrow());
            assertEquals(28, remerged.distinctOrderCount());
            assertEquals(Duration.ofSeconds(4), remerged.getDuration());
            assertFalse(remerged.playVanillaSound());
        }

        @Test
        @DisplayName("scopes toast token by profile, topic, productId, and side without ruleId")
        void toastTokenScopesByProfileTopicProductAndSide() {
            ProfileKey main = profile.requireActiveProfile();
            ProfileKey alt = RequestFixtures.profile("AltProfile");
            Order buy1 = OrderFixtures.buyOrder("ENCHANTED_DIAMOND", 1200.0, 64, BASE_TIME_MS);
            Order buy2 = OrderFixtures.buyOrder("ENCHANTED_DIAMOND", 1201.0, 32, BASE_TIME_MS);
            Order sell = OrderFixtures.sellOrder("ENCHANTED_DIAMOND", 1200.0, 64, BASE_TIME_MS);
            Order otherProduct = OrderFixtures.buyOrder("BOOSTER_COOKIE", 10_000_000.0, 1, BASE_TIME_MS);

            OrderToastHolder base = new OrderToastHolder(
                    NotificationFixtures.orderSubject(buy1).topic(OrderNotificationTopic.OUTBID).profile(main).build(),
                    Set.of(buy1.id()), Duration.ofSeconds(5), true, () -> true);
            OrderToastHolder sameSlot = new OrderToastHolder(
                    NotificationFixtures.orderSubject(buy2).topic(OrderNotificationTopic.OUTBID).profile(main).build(),
                    Set.of(buy2.id()), Duration.ofSeconds(5), true, () -> true);
            OrderToastHolder diffTopic = new OrderToastHolder(
                    NotificationFixtures.orderSubject(buy1).topic(OrderNotificationTopic.FILLED).profile(main).build(),
                    Set.of(buy1.id()), Duration.ofSeconds(5), true, () -> true);
            OrderToastHolder diffProfile = new OrderToastHolder(
                    NotificationFixtures.orderSubject(buy1).topic(OrderNotificationTopic.OUTBID).profile(alt).build(),
                    Set.of(buy1.id()), Duration.ofSeconds(5), true, () -> true);
            OrderToastHolder diffSide = new OrderToastHolder(
                    NotificationFixtures.orderSubject(sell).topic(OrderNotificationTopic.OUTBID).profile(main).build(),
                    Set.of(sell.id()), Duration.ofSeconds(5), true, () -> true);
            OrderToastHolder diffProduct = new OrderToastHolder(
                    NotificationFixtures.orderSubject(otherProduct).topic(OrderNotificationTopic.OUTBID).profile(main).build(),
                    Set.of(otherProduct.id()), Duration.ofSeconds(5), true, () -> true);

            assertEquals(base.getToken(), sameSlot.getToken());
            assertNotEquals(base.getToken(), diffTopic.getToken());
            assertNotEquals(base.getToken(), diffProfile.getToken());
            assertNotEquals(base.getToken(), diffSide.getToken());
            assertNotEquals(base.getToken(), diffProduct.getToken());
        }

        @Test
        @DisplayName("shows SkyBlock item + logo badge on SkyBlock and promotes logo off SkyBlock")
        void switchesIconAndBadgeBasedOnSkyBlockState() {
            ProfileKey main = profile.requireActiveProfile();
            Order order = OrderFixtures.buyOrder("ENCHANTED_DIAMOND", 1200.0, 64, BASE_TIME_MS);
            OrderNotificationSubject sub = NotificationFixtures.orderSubject(order)
                    .topic(OrderNotificationTopic.FILLED).profile(main).build();

            OrderToastHolder onSkyBlock = new OrderToastHolder(sub, Set.of(order.id()), Duration.ofSeconds(5), true, () -> true);
            assertInstanceOf(ToastIcon.Item.class, onSkyBlock.getIcon());
            assertInstanceOf(ToastIcon.Sprite.class, onSkyBlock.getBadgeIcon());

            OrderToastHolder offSkyBlock = new OrderToastHolder(sub, Set.of(order.id()), Duration.ofSeconds(5), true, () -> false);
            assertInstanceOf(ToastIcon.Sprite.class, offSkyBlock.getIcon());
            assertSame(ToastIcon.NONE, offSkyBlock.getBadgeIcon());

            assertTrue(NotificationCondition.onSkyBlock().testSubject(sub));
            eventBus.setOnSkyBlock(false);
            assertFalse(NotificationCondition.onSkyBlock().testSubject(sub));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("OrderNotificationRenderer")
    class Rendering {
        @Test
        @DisplayName("rejects empty subject lists")
        void rejectsEmptySubjects() {
            OrderNotificationRule rule = new OrderNotificationRule();
            OrderNotificationRenderer renderer = OrderNotificationRenderer.snapshot(rule);
            NotificationRoute route = rule.toRoute(OrderNotificationTopic.OUTBID);

            assertThrows(IllegalArgumentException.class, () -> renderer.render(List.of(), route));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("topicSideMatrix")
        @DisplayName("renders single and batched copy, toast color, and OS urgency for every topic and side")
        void rendersTopicSideMatrix(TopicSideCase testCase) {
            ProfileKey main = profile.requireActiveProfile();
            OrderNotificationRule rule = NotificationFixtures.orderRule()
                    .topics(testCase.topic())
                    .channels(NotificationBusType.TOAST, NotificationBusType.CHAT, NotificationBusType.OS)
                    .build();
            OrderNotificationRenderer renderer = OrderNotificationRenderer.snapshot(rule);
            NotificationRoute route = rule.toRoute(testCase.topic());

            Order order1 = OrderFixtures.order("ENCHANTED_DIAMOND", testCase.side())
                    .price(1500.5).amount(100).fill(testCase.topic() == OrderNotificationTopic.PARTIALLY_FILLED ? 25 : 0)
                    .placedAt(BASE_TIME_MS).build();
            Order order2 = OrderFixtures.order("ENCHANTED_DIAMOND", testCase.side())
                    .price(1500.5).amount(100).fill(testCase.topic() == OrderNotificationTopic.PARTIALLY_FILLED ? 25 : 0)
                    .placedAt(BASE_TIME_MS + 1).build();
            String singularSide = testCase.side() == TransactionType.Side.BUY ? "Buy Order" : "Sell Offer";
            String pluralSide = testCase.side() == TransactionType.Side.BUY ? "Buy Orders" : "Sell Offers";

            NotificationArtifact single = renderer.render(
                    List.of(NotificationFixtures.orderSubject(order1)
                            .topic(testCase.topic()).profile(main).filledDelta(25).build()),
                    route
            );
            ToastHolder singleToast = single.payload(BusPayload.Key.TOAST).orElseThrow().toast();
            assertEquals(
                    ToastTheme.argbOf(testCase.expectedColor(), ToastProgress.DEFAULT_BAR_COLOR),
                    singleToast.getProgress().barColor()
            );
            assertEquals("Enchanted Diamond @ 1,500.5", singleToast.getBody().orElseThrow().getString());
            assertEquals(testCase.expectedUrgency(), single.payload(BusPayload.Key.OS).orElseThrow().urgency());
            assertTrue(single.payload(BusPayload.Key.CHAT).orElseThrow().message().getString().contains(singularSide));

            NotificationArtifact batched = renderer.render(
                    List.of(
                            NotificationFixtures.orderSubject(order1).topic(testCase.topic()).profile(main).filledDelta(25).build(),
                            NotificationFixtures.orderSubject(order2).topic(testCase.topic()).profile(main).filledDelta(25).build()
                    ),
                    route
            );
            ToastHolder batchedToast = batched.payload(BusPayload.Key.TOAST).orElseThrow().toast();
            assertEquals(testCase.expectedTitle() + " (2 " + pluralSide + ")", batchedToast.getTitle().getString());
            assertEquals("Enchanted Diamond", batchedToast.getBody().orElseThrow().getString());
            String batchedChat = batched.payload(BusPayload.Key.CHAT).orElseThrow().message().getString();
            assertTrue(batchedChat.startsWith(testCase.expectedChatLead() + "2 " + pluralSide + " for Enchanted Diamond" + testCase.expectedBatchSuffix()));
        }

        @ParameterizedTest(name = "{0}/{1} -> \"{2}\"")
        @CsvSource(delimiter = '|', value = {
                "0   | 100  | 0%",
                "1   | 1000 | <1%",
                "1   | 100  | 1%",
                "50  | 100  | 50%",
                "999 | 1000 | 99%",
                "100 | 100  | 100%"
        })
        @DisplayName("formats PARTIALLY_FILLED percentage labels across edge cases")
        void formatsPartialFillPercentBoundaries(int filled, int original, String expectedPct) {
            ProfileKey main = profile.requireActiveProfile();
            OrderNotificationRule rule = NotificationFixtures.orderRule()
                    .topics(OrderNotificationTopic.PARTIALLY_FILLED)
                    .channels(NotificationBusType.TOAST, NotificationBusType.CHAT)
                    .build();
            OrderNotificationRenderer renderer = OrderNotificationRenderer.snapshot(rule);
            Order order = OrderFixtures.buy("ENCHANTED_DIAMOND")
                    .price(100.0).amount(original).fill(filled).placedAt(BASE_TIME_MS).build();

            NotificationArtifact artifact = renderer.render(
                    List.of(NotificationFixtures.orderSubject(order)
                            .topic(OrderNotificationTopic.PARTIALLY_FILLED).profile(main).filledDelta(filled).build()),
                    rule.toRoute(OrderNotificationTopic.PARTIALLY_FILLED)
            );
            assertEquals(expectedPct + " Filled", artifact.payload(BusPayload.Key.TOAST).orElseThrow().toast().getTitle().getString());
            assertTrue(artifact.payload(BusPayload.Key.CHAT).orElseThrow().message().getString().startsWith(expectedPct + "! "));
        }

        @Test
        @DisplayName("formats peer attribution, clickable commands, unknown prices, and preserves Locale.US formatting")
        void rendersPeerAttributionClickAndLocaleInvariance() {
            Locale previousLocale = Locale.getDefault();
            try {
                Locale.setDefault(Locale.GERMANY);

                ProfileKey main = profile.requireActiveProfile();
                OrderNotificationRule rule = NotificationFixtures.orderRule()
                        .allChannels()
                        .clickCommand(BazaarChatCommand.SEARCH_ITEM)
                        .autoCommand(BazaarChatCommand.OPEN_ORDERS)
                        .build();

                OrderNotificationRenderer renderer = OrderNotificationRenderer.snapshot(rule);
                NotificationRoute route = rule.toRoute(OrderNotificationTopic.OUTBID);

                Order peerSell = OrderFixtures.sell("ENCHANTED_DIAMOND").price(1500.5).amount(1000).placedAt(BASE_TIME_MS).coopPeer("Teammate").build();
                NotificationArtifact outbidArtifact = renderer.render(
                        List.of(NotificationFixtures.orderSubject(peerSell)
                                .topic(OrderNotificationTopic.OUTBID).profile(main).build()),
                        route
                );

                BusPayload.Chat chat = outbidArtifact.payload(BusPayload.Key.CHAT).orElseThrow();
                assertTrue(chat.message().getString().contains(
                        "Outbid! Their Sell Offer is no longer the top offer for 1,000× Enchanted Diamond @ 1,500.5"));
                NotificationAssertions.assertClickableCommand(chat.message(), "/bz Enchanted Diamond");

                BusPayload.Os os = outbidArtifact.payload(BusPayload.Key.OS).orElseThrow();
                assertEquals(BazaarUtils.MOD_NAME, os.title());
                assertEquals(BusPayload.Os.Urgency.NORMAL, os.urgency());
                assertFalse(os.body().contains("["));

                assertTrue(outbidArtifact.payload(BusPayload.Key.TOAST).isPresent());
                assertTrue(outbidArtifact.payload(BusPayload.Key.SOUND).isPresent());
                assertEquals("managebazaarorders",
                        outbidArtifact.payload(BusPayload.Key.COMMAND).orElseThrow().normalizedCommand());

                Order unknownPrice = OrderFixtures.buy("BOOSTER_COOKIE").unknownPrice().unknownSlot().amount(2).placedAt(BASE_TIME_MS).filledAt(BASE_TIME_MS).build();
                NotificationArtifact unknownArtifact = renderer.render(
                        List.of(NotificationFixtures.orderSubject(unknownPrice)
                                .topic(OrderNotificationTopic.FILLED).profile(main).build()),
                        rule.toRoute(OrderNotificationTopic.FILLED)
                );
                assertFalse(unknownArtifact.payload(BusPayload.Key.CHAT).orElseThrow().message().getString().contains("@"));
                assertEquals("Booster Cookie",
                        unknownArtifact.payload(BusPayload.Key.TOAST).orElseThrow().toast().getBody().orElseThrow().getString());
            } finally {
                Locale.setDefault(previousLocale);
            }
        }

        @Test
        @DisplayName("freezes renderer snapshot against subsequent rule and channel edits")
        void rendererSnapshotIsImmutable() {
            config.setToastDurationMs(5000).setMasterSoundVolume(1.0f);
            OrderNotificationRule rule = NotificationFixtures.orderRule()
                    .allChannels()
                    .sound("minecraft:block.note_block.pling", 0.6f, 1.2f)
                    .clickCommand(BazaarChatCommand.SEARCH_ITEM)
                    .autoCommand(BazaarChatCommand.OPEN_ORDERS)
                    .build();

            OrderNotificationRenderer renderer = OrderNotificationRenderer.snapshot(rule);
            NotificationRoute route = rule.toRoute(OrderNotificationTopic.OUTBID);

            // Mutate rule and global channel defaults after snapshot capture.
            config.setToastDurationMs(15000).setMasterSoundVolume(0.0f);
            rule.soundVolume = 0.0f;
            rule.clickCommand = BazaarChatCommand.OPEN_BAZAAR;
            rule.autoCommand = BazaarChatCommand.OPEN_BAZAAR;

            Order order = OrderFixtures.buyOrder("ENCHANTED_DIAMOND", 100.0, 64, BASE_TIME_MS);
            NotificationArtifact artifact = renderer.render(
                    List.of(NotificationFixtures.orderSubject(order)
                            .topic(OrderNotificationTopic.OUTBID).profile(profile.requireActiveProfile()).build()),
                    route
            );

            assertEquals(Duration.ofMillis(5000), artifact.payload(BusPayload.Key.TOAST).orElseThrow().toast().getDuration());
            assertEquals(0.6f, artifact.payload(BusPayload.Key.SOUND).orElseThrow().sound().getSoundVolume(), 1e-5f);
            assertEquals("managebazaarorders", artifact.payload(BusPayload.Key.COMMAND).orElseThrow().normalizedCommand());
            NotificationAssertions.assertClickableCommand(
                    artifact.payload(BusPayload.Key.CHAT).orElseThrow().message(), "/bz Enchanted Diamond");
        }

        @Test
        @DisplayName("batches distinct orders with summed filledDelta, prefixes off-profile alerts, and suppresses click hints off-profile or off-SkyBlock")
        void formatsBatchedAndOffProfileNotifications() {
            ProfileKey alt = RequestFixtures.profile("Mango");
            OrderNotificationRule rule = NotificationFixtures.orderRule()
                    .channels(NotificationBusType.TOAST, NotificationBusType.CHAT)
                    .build();
            OrderNotificationRenderer renderer = OrderNotificationRenderer.snapshot(rule);
            NotificationRoute route = rule.toRoute(OrderNotificationTopic.PARTIALLY_FILLED);

            Order order1 = OrderFixtures.buy("ENCHANTED_DIAMOND").price(100.0).amount(100).partiallyFilled(20, BASE_TIME_MS + 1).placedAt(BASE_TIME_MS).build();
            Order order2 = OrderFixtures.buy("ENCHANTED_DIAMOND").price(100.0).amount(100).partiallyFilled(30, BASE_TIME_MS + 2).placedAt(BASE_TIME_MS).build();
            List<OrderNotificationSubject> batch = List.of(
                    NotificationFixtures.orderSubject(order1).topic(OrderNotificationTopic.PARTIALLY_FILLED).profile(alt).filledDelta(20).build(),
                    NotificationFixtures.orderSubject(order2).topic(OrderNotificationTopic.PARTIALLY_FILLED).profile(alt).filledDelta(30).build()
            );

            NotificationArtifact artifact = renderer.render(batch, route);
            assertEquals(2, artifact.batchSize());

            ToastHolder toast = artifact.payload(BusPayload.Key.TOAST).orElseThrow().toast();
            assertEquals("[Mango] Partially Filled (2 Buy Orders)", toast.getTitle().getString());

            Component chat = artifact.payload(BusPayload.Key.CHAT).orElseThrow().message();
            assertEquals("[Mango] Partially Filled! 2 Buy Orders for Enchanted Diamond are partially filled (+50×)", chat.getString());
            NotificationAssertions.assertNotClickable(chat);

            eventBus.setOnSkyBlock(false);
            ProfileKey main = profile.requireActiveProfile();
            NotificationArtifact offSb = renderer.render(
                    List.of(NotificationFixtures.orderSubject(order1).topic(OrderNotificationTopic.FILLED).profile(main).build()),
                    rule.toRoute(OrderNotificationTopic.FILLED)
            );
            NotificationAssertions.assertNotClickable(offSb.payload(BusPayload.Key.CHAT).orElseThrow().message());
        }

        Stream<TopicSideCase> topicSideMatrix() {
            return Stream.of(
                    new TopicSideCase(OrderNotificationTopic.COMPETITIVE, TransactionType.Side.BUY, "Competitive", "Competitive! ", " are now top offers", ChatFormatting.GREEN, BusPayload.Os.Urgency.LOW),
                    new TopicSideCase(OrderNotificationTopic.COMPETITIVE, TransactionType.Side.SELL, "Competitive", "Competitive! ", " are now top offers", ChatFormatting.GREEN, BusPayload.Os.Urgency.LOW),
                    new TopicSideCase(OrderNotificationTopic.MATCHED, TransactionType.Side.BUY, "Matched", "Matched! ", " now match the best price", ChatFormatting.YELLOW, BusPayload.Os.Urgency.NORMAL),
                    new TopicSideCase(OrderNotificationTopic.MATCHED, TransactionType.Side.SELL, "Matched", "Matched! ", " now match the best price", ChatFormatting.YELLOW, BusPayload.Os.Urgency.NORMAL),
                    new TopicSideCase(OrderNotificationTopic.OUTBID, TransactionType.Side.BUY, "Outbid", "Outbid! ", " are no longer top offers", ChatFormatting.RED, BusPayload.Os.Urgency.NORMAL),
                    new TopicSideCase(OrderNotificationTopic.OUTBID, TransactionType.Side.SELL, "Outbid", "Outbid! ", " are no longer top offers", ChatFormatting.RED, BusPayload.Os.Urgency.NORMAL),
                    new TopicSideCase(OrderNotificationTopic.FILLED, TransactionType.Side.BUY, "Filled", "Filled! ", " were completely filled", ChatFormatting.GREEN, BusPayload.Os.Urgency.LOW),
                    new TopicSideCase(OrderNotificationTopic.FILLED, TransactionType.Side.SELL, "Filled", "Filled! ", " were completely filled", ChatFormatting.GREEN, BusPayload.Os.Urgency.LOW),
                    new TopicSideCase(OrderNotificationTopic.PARTIALLY_FILLED, TransactionType.Side.BUY, "Partially Filled", "Partially Filled! ", " are partially filled", ChatFormatting.YELLOW, BusPayload.Os.Urgency.LOW),
                    new TopicSideCase(OrderNotificationTopic.PARTIALLY_FILLED, TransactionType.Side.SELL, "Partially Filled", "Partially Filled! ", " are partially filled", ChatFormatting.YELLOW, BusPayload.Os.Urgency.LOW),
                    new TopicSideCase(OrderNotificationTopic.EXPIRED, TransactionType.Side.BUY, "Expired", "Expired! ", " expired", ChatFormatting.RED, BusPayload.Os.Urgency.LOW),
                    new TopicSideCase(OrderNotificationTopic.EXPIRED, TransactionType.Side.SELL, "Expired", "Expired! ", " expired", ChatFormatting.RED, BusPayload.Os.Urgency.LOW)
            );
        }

        record TopicSideCase(
                OrderNotificationTopic topic,
                TransactionType.Side side,
                String expectedTitle,
                String expectedChatLead,
                String expectedBatchSuffix,
                ChatFormatting expectedColor,
                BusPayload.Os.Urgency expectedUrgency
        ) {
            @Override
            public String toString() {
                return topic + " / " + side;
            }
        }
    }
}
