package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientReflection;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.NotificationFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundCue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("NotificationCondition")
class NotificationConditionTest {
    private static final NotificationSubject SUBJECT = NotificationFixtures.subject(OrderNotificationTopic.OUTBID)
            .batchKey("cond-key")
            .label("cond-subject")
            .build();

    @RegisterExtension
    final BazaarScreenFixture screens = BazaarScreenFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Boolean lattice laws")
    class BooleanLatticeLaws {
        private final NotificationCondition<BusPayload> flag = NotificationCondition.of("Flag", () -> true);
        private final NotificationCondition<BusPayload> top = NotificationCondition.always();
        private final NotificationCondition<BusPayload> bottom = NotificationCondition.never();

        @ParameterizedTest(name = "{0}")
        @MethodSource("latticeCases")
        @DisplayName("simplifies algebraic identities to canonical singletons or operands")
        void simplifiesAlgebraicIdentities(LatticeCase testCase) {
            assertSame(testCase.expected(), testCase.actual());
        }

        @Test
        @DisplayName("short-circuits RHS evaluation in And and Or combinators")
        void shortCircuitsRhsEvaluation() {
            AtomicInteger rhsCalls = new AtomicInteger();
            NotificationCondition<BusPayload> rhs = NotificationCondition.of("Rhs", () -> {
                rhsCalls.incrementAndGet();
                return true;
            });
            NotificationCondition<BusPayload> alwaysFalse = NotificationCondition.of("False", () -> false);
            NotificationCondition<BusPayload> alwaysTrue = NotificationCondition.of("True", () -> true);

            assertFalse(alwaysFalse.and(rhs).testSubject(SUBJECT));
            assertEquals(0, rhsCalls.get(), "AND must short-circuit when LHS is false");

            assertTrue(alwaysTrue.or(rhs).testSubject(SUBJECT));
            assertEquals(0, rhsCalls.get(), "OR must short-circuit when LHS is true");

            assertTrue(alwaysTrue.and(rhs).testSubject(SUBJECT));
            assertEquals(1, rhsCalls.get());
        }

        @Test
        @DisplayName("empty all() returns always(), empty any() returns never(), and narrow() preserves identity")
        void emptyListCombinatorsAndNarrow() {
            assertSame(NotificationCondition.always(), NotificationCondition.all(List.of()));
            assertSame(NotificationCondition.never(), NotificationCondition.any(List.of()));

            NotificationCondition<BusPayload.Chat> narrowed = flag.narrow();
            assertSame(flag, narrowed);
            assertTrue(narrowed.testSubject(SUBJECT));
        }

        Stream<LatticeCase> latticeCases() {
            return Stream.of(
                    new LatticeCase("a && TOP == a", flag.and(top), flag),
                    new LatticeCase("TOP && a == a", top.and(flag), flag),
                    new LatticeCase("a && BOTTOM == BOTTOM", flag.and(bottom), bottom),
                    new LatticeCase("BOTTOM && a == BOTTOM", bottom.and(flag), bottom),
                    new LatticeCase("a || BOTTOM == a", flag.or(bottom), flag),
                    new LatticeCase("BOTTOM || a == a", bottom.or(flag), flag),
                    new LatticeCase("a || TOP == TOP", flag.or(top), top),
                    new LatticeCase("TOP || a == TOP", top.or(flag), top),
                    new LatticeCase("a && a == a (idempotence)", flag.and(flag), flag),
                    new LatticeCase("a || a == a (idempotence)", flag.or(flag), flag),
                    new LatticeCase("a && !a == BOTTOM (complement)", flag.and(flag.negate()), bottom),
                    new LatticeCase("!a && a == BOTTOM (complement)", flag.negate().and(flag), bottom),
                    new LatticeCase("a || !a == TOP (complement)", flag.or(flag.negate()), top),
                    new LatticeCase("!a || a == TOP (complement)", flag.negate().or(flag), top),
                    new LatticeCase("!!a == a (double negation)", flag.negate().negate(), flag),
                    new LatticeCase("!TOP == BOTTOM", top.negate(), bottom),
                    new LatticeCase("!BOTTOM == TOP", bottom.negate(), top)
            );
        }

        record LatticeCase(
                String label,
                NotificationCondition<BusPayload> actual,
                NotificationCondition<BusPayload> expected
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("Payload guards")
    class PayloadGuards {
        @Test
        @DisplayName("SOUND_PLAYABLE and COMMAND_NON_EMPTY reject null or undeliverable payloads")
        void payloadGuardsRejectNullOrUndeliverable() {
            BusPayload.Sound playable = new BusPayload.Sound(
                    SoundCue.ui(Identifier.withDefaultNamespace("ui.button.click"), 0.5f, 1.0f));
            BusPayload.Sound silent = new BusPayload.Sound(SoundCue.silent());
            BusPayload.Sound zeroVolume = new BusPayload.Sound(
                    SoundCue.ui(Identifier.withDefaultNamespace("ui.button.click"), 0.0f, 1.0f));

            assertFalse(NotificationCondition.SOUND_PLAYABLE.test(SUBJECT, null));
            assertFalse(NotificationCondition.SOUND_PLAYABLE.test(SUBJECT, silent));
            assertFalse(NotificationCondition.SOUND_PLAYABLE.test(SUBJECT, zeroVolume));
            assertTrue(NotificationCondition.SOUND_PLAYABLE.test(SUBJECT, playable));

            assertFalse(NotificationCondition.COMMAND_NON_EMPTY.test(SUBJECT, null));
            assertFalse(NotificationCondition.COMMAND_NON_EMPTY.test(SUBJECT, new BusPayload.Command("   /")));
            assertTrue(NotificationCondition.COMMAND_NON_EMPTY.test(SUBJECT, new BusPayload.Command("/bz")));
        }
    }

    @Nested
    @DisplayName("Minecraft client conditions")
    class ClientConditions {
        @Test
        @DisplayName("windowUnfocused, guiReady, and playerPresent reflect client state safely when null")
        void evaluatesClientStateConditions() {
            NotificationCondition<BusPayload> unfocused = NotificationCondition.windowUnfocused();
            NotificationCondition<BusPayload> guiReady = NotificationCondition.guiReady();
            NotificationCondition<BusPayload> playerPresent = NotificationCondition.playerPresent();

            Minecraft client = Mockito.mock(Minecraft.class);
            Gui gui = Mockito.mock(Gui.class);
            LocalPlayer player = Mockito.mock(LocalPlayer.class);
            ClientLevel level = Mockito.mock(ClientLevel.class);

            try (MockedStatic<Minecraft> minecraft = Mockito.mockStatic(Minecraft.class)) {
                minecraft.when(Minecraft::getInstance).thenReturn(null);
                assertFalse(unfocused.testSubject(SUBJECT));
                assertFalse(guiReady.testSubject(SUBJECT));
                assertFalse(playerPresent.testSubject(SUBJECT));

                minecraft.when(Minecraft::getInstance).thenReturn(client);
                Mockito.when(client.isWindowActive()).thenReturn(true);
                assertFalse(unfocused.testSubject(SUBJECT));
                Mockito.when(client.isWindowActive()).thenReturn(false);
                assertTrue(unfocused.testSubject(SUBJECT));

                assertFalse(guiReady.testSubject(SUBJECT));
                MinecraftClientReflection.setClientGui(client, gui);
                assertTrue(guiReady.testSubject(SUBJECT));

                assertFalse(playerPresent.testSubject(SUBJECT));
                client.player = player;
                assertFalse(playerPresent.testSubject(SUBJECT));
                client.level = level;
                assertTrue(playerPresent.testSubject(SUBJECT));
            }
        }
    }

    @Nested
    @DisplayName("notOnScreen condition")
    class NotOnScreenCondition {
        @Test
        @DisplayName("passes when no screen or unrelated screen is open and blocks matching types and child screens")
        void evaluatesActiveScreenAgainstBlockedTypesAndHierarchy() {
            NotificationCondition<BusPayload> guard = NotificationCondition.notOnScreen(
                    BazaarScreenType.ORDERS_PAGE,
                    BazaarScreenType.ORDER_OPTIONS
            );
            assertEquals("NotOnScreen(ORDERS_PAGE,ORDER_OPTIONS)", guard.describe());
            assertTrue(guard.testSubject(SUBJECT));

            screens.setCurrentScreen(Mockito.mock(Screen.class), BazaarScreenType.ORDERS_PAGE);
            assertFalse(guard.testSubject(SUBJECT));

            screens.setCurrentScreen(Mockito.mock(Screen.class), BazaarScreenType.ORDER_OPTIONS);
            assertFalse(guard.testSubject(SUBJECT));

            // Child screen types belonging to ORDER_OPTIONS must also be blocked via ScreenType.includes().
            screens.setCurrentScreen(Mockito.mock(Screen.class), BazaarScreenType.SELL_OFFER_OPTIONS);
            assertFalse(guard.testSubject(SUBJECT));

            screens.setCurrentScreen(Mockito.mock(Screen.class), BazaarScreenType.PRODUCT_PAGE);
            assertTrue(guard.testSubject(SUBJECT));
        }
    }
}
