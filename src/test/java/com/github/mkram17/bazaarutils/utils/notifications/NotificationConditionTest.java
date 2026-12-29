package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.NotificationFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundCue;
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
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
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

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @Nested
    @DisplayName("Boolean lattice laws")
    class BooleanLatticeLaws {
        private static final NotificationCondition<BusPayload> FLAG = NotificationCondition.of("Flag", () -> true);
        private static final NotificationCondition<BusPayload> TOP = NotificationCondition.always();
        private static final NotificationCondition<BusPayload> BOTTOM = NotificationCondition.never();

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

            NotificationCondition<BusPayload.Chat> narrowed = FLAG.narrow();
            assertSame(FLAG, narrowed);
            assertTrue(narrowed.testSubject(SUBJECT));
        }

        static Stream<LatticeCase> latticeCases() {
            return Stream.of(
                    new LatticeCase("a && TOP == a", FLAG.and(TOP), FLAG),
                    new LatticeCase("TOP && a == a", TOP.and(FLAG), FLAG),
                    new LatticeCase("a && BOTTOM == BOTTOM", FLAG.and(BOTTOM), BOTTOM),
                    new LatticeCase("BOTTOM && a == BOTTOM", BOTTOM.and(FLAG), BOTTOM),
                    new LatticeCase("a || BOTTOM == a", FLAG.or(BOTTOM), FLAG),
                    new LatticeCase("BOTTOM || a == a", BOTTOM.or(FLAG), FLAG),
                    new LatticeCase("a || TOP == TOP", FLAG.or(TOP), TOP),
                    new LatticeCase("TOP || a == TOP", TOP.or(FLAG), TOP),
                    new LatticeCase("a && a == a (idempotence)", FLAG.and(FLAG), FLAG),
                    new LatticeCase("a || a == a (idempotence)", FLAG.or(FLAG), FLAG),
                    new LatticeCase("a && !a == BOTTOM (complement)", FLAG.and(FLAG.negate()), BOTTOM),
                    new LatticeCase("!a && a == BOTTOM (complement)", FLAG.negate().and(FLAG), BOTTOM),
                    new LatticeCase("a || !a == TOP (complement)", FLAG.or(FLAG.negate()), TOP),
                    new LatticeCase("!a || a == TOP (complement)", FLAG.negate().or(FLAG), TOP),
                    new LatticeCase("!!a == a (double negation)", FLAG.negate().negate(), FLAG),
                    new LatticeCase("!TOP == BOTTOM", TOP.negate(), BOTTOM),
                    new LatticeCase("!BOTTOM == TOP", BOTTOM.negate(), TOP)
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

            Gui gui = Mockito.mock(Gui.class);
            LocalPlayer player = Mockito.mock(LocalPlayer.class);
            ClientLevel level = Mockito.mock(ClientLevel.class);

            try (MinecraftClientFixture minecraft = new MinecraftClientFixture()) {
                minecraft.detachClient();
                assertFalse(unfocused.testSubject(SUBJECT));
                assertFalse(guiReady.testSubject(SUBJECT));
                assertFalse(playerPresent.testSubject(SUBJECT));

                minecraft.setClient(minecraft.client());
                minecraft.setWindowActive(true);
                assertFalse(unfocused.testSubject(SUBJECT));
                minecraft.setWindowActive(false);
                assertTrue(unfocused.testSubject(SUBJECT));

                assertFalse(guiReady.testSubject(SUBJECT));
                minecraft.withGui(gui);
                assertTrue(guiReady.testSubject(SUBJECT));

                assertFalse(playerPresent.testSubject(SUBJECT));
                minecraft.withLocalPlayer(player);
                assertFalse(playerPresent.testSubject(SUBJECT));
                minecraft.withLevel(level);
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

            screens.setCurrentScreen(Mockito.mock(Screen.class), BazaarScreenType.SELL_OFFER_OPTIONS);
            assertFalse(guard.testSubject(SUBJECT));

            screens.setCurrentScreen(Mockito.mock(Screen.class), BazaarScreenType.PRODUCT_PAGE);
            assertTrue(guard.testSubject(SUBJECT));
        }
    }
}
