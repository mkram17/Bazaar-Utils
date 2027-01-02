package com.github.mkram17.bazaarutils.config.features.notification;

import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.config.features.notification.NotificationsConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.NotificationFixtures;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundRef;
import com.github.mkram17.bazaarutils.utils.notifications.BusPayload;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationCondition;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationRoute;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("NotificationsConfig & OrderNotificationRule")
class NotificationsConfigTest {
    @RegisterExtension
    final NotificationsConfigFixture config = NotificationsConfigFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("NotificationsConfig global settings & route compilation")
    class GlobalSettingsAndRoutes {
        @Test
        @DisplayName("isChannelMuted handles null, empty, and matched channel arrays")
        void checksMutedChannels() {
            config.setMutedChannels(null);
            assertFalse(NotificationsConfig.isChannelMuted(NotificationBusType.TOAST));

            config.muteChannels(NotificationBusType.SOUND, NotificationBusType.OS);
            assertTrue(NotificationsConfig.isChannelMuted(NotificationBusType.SOUND));
            assertTrue(NotificationsConfig.isChannelMuted(NotificationBusType.OS));
            assertFalse(NotificationsConfig.isChannelMuted(NotificationBusType.CHAT));
        }

        @ParameterizedTest(name = "enabled={0} ({1},{2},{3}) -> enabled={4} ({5},{6},{7})")
        @CsvSource(delimiter = '|', value = {
                "false | 2000 | 6000 | 8 | false | 0   | 0    | 1",
                "true  | 10   | 50   | 1 | true  | 100 | 100  | 2",
                "true  | 500  | 200  | 4 | true  | 500 | 500  | 4",
                "true  | 1500 | 6000 | 8 | true  | 1500| 6000 | 8"
        })
        @DisplayName("batchPolicy returns immediate when disabled and clamps invalid bounds when enabled")
        void compilesBatchPolicyWithClamping(
                boolean enabled,
                int windowMs,
                int maxWaitMs,
                int maxSize,
                boolean expectedEnabled,
                long expectedWindowMs,
                long expectedMaxWaitMs,
                int expectedMaxSize
        ) {
            config.setBatching(enabled, windowMs, maxWaitMs, maxSize);

            NotificationRoute.BatchPolicy policy = NotificationsConfig.batchPolicy();
            assertEquals(expectedEnabled, policy.enabled());
            assertEquals(Duration.ofMillis(expectedWindowMs), policy.window());
            assertEquals(Duration.ofMillis(expectedMaxWaitMs), policy.maxWait());
            assertEquals(expectedMaxSize, policy.maxBatchSize());
            assertEquals(enabled, new NotificationsConfig.WhenBatchingEnabled().shouldShow(Optional.empty()));
        }

        @Test
        @DisplayName("compileRoute strips muted and null channels, attaches WindowUnfocused to OS, and respects allowBatch")
        void compilesRouteWithMutesNullsAndOsGuard() {
            config.muteChannels(NotificationBusType.SOUND)
                    .setOsOnlyWhenUnfocused(true)
                    .setBatching(true);

            NotificationRoute route = NotificationsConfig.compileRoute(
                    OrderNotificationTopic.OUTBID,
                    new NotificationBusType[]{
                            NotificationBusType.TOAST,
                            null,
                            NotificationBusType.SOUND,
                            NotificationBusType.OS
                    },
                    false,
                    NotificationCondition.always()
            );

            assertFalse(route.batchPolicy().enabled());
            assertEquals(Set.of(NotificationBusType.TOAST, NotificationBusType.OS), route.enabledBuses());
            assertEquals("WindowUnfocused", route.busConditionFor(BusPayload.Key.OS).describe());

            NotificationRoute nullChannels = NotificationsConfig.compileRoute(
                    OrderNotificationTopic.OUTBID, null, true, NotificationCondition.always());
            assertTrue(nullChannels.enabledBuses().isEmpty());

            config.muteChannels(NotificationBusType.TOAST, NotificationBusType.OS);
            NotificationRoute allMuted = NotificationsConfig.compileRoute(
                    OrderNotificationTopic.OUTBID,
                    new NotificationBusType[]{ NotificationBusType.TOAST, NotificationBusType.OS },
                    true,
                    NotificationCondition.always());
            assertTrue(allMuted.enabledBuses().isEmpty());

            config.muteChannels().setOsOnlyWhenUnfocused(false);
            NotificationRoute alwaysOs = NotificationsConfig.compileRoute(
                    OrderNotificationTopic.OUTBID,
                    new NotificationBusType[]{ NotificationBusType.OS },
                    true,
                    NotificationCondition.always()
            );
            assertTrue(alwaysOs.batchPolicy().enabled());
            assertEquals("Always", alwaysOs.busConditionFor(BusPayload.Key.OS).describe());
        }

        @ParameterizedTest(name = "master={0}, rule={1} -> effective={2}")
        @CsvSource(delimiter = '|', value = {
                "0.5  | 0.8  | 0.4",
                "0.5  | -0.5 | 0.0",
                "-1.0 | 1.0  | 0.0",
                "1.5  | 1.0  | 1.5"
        })
        @DisplayName("ChannelsConfig.effectiveSoundVolume clamps negative master and rule volumes")
        void clampsSoundVolumes(float masterVolume, float ruleVolume, float expected) {
            config.setMasterSoundVolume(masterVolume);
            assertEquals(expected, NotificationsConfig.CHANNELS.effectiveSoundVolume(ruleVolume), 1e-5f);
        }

        @ParameterizedTest(name = "toastDurationMs={0} -> {1}ms")
        @CsvSource(delimiter = '|', value = {
                "-100 | 1000",
                "200  | 1000",
                "1000 | 1000",
                "7500 | 7500"
        })
        @DisplayName("ChannelsConfig floors toastDuration at 1000ms and falls back null audioSource to UI")
        void clampsToastDurationAndAudioSource(int rawDurationMs, long expectedDurationMs) {
            config.setAudioSource(null).setToastDurationMs(rawDurationMs);
            assertEquals(AudioSource.UI, NotificationsConfig.CHANNELS.effectiveAudioSource());
            assertEquals(Duration.ofMillis(expectedDurationMs), NotificationsConfig.CHANNELS.toastDuration());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("OrderNotificationRule presets, guards, snapshots, and UI metadata")
    class OrderRules {
        @Test
        @DisplayName("constructors produce distinct rule IDs and evaluate configured topics and channels")
        void constructorsAssignDistinctIdsAndEvaluateTopicsAndChannels() {
            OrderNotificationRule defaultRule = new OrderNotificationRule();
            OrderNotificationRule customRule = new OrderNotificationRule(
                    false,
                    new OrderNotificationTopic[] { OrderNotificationTopic.FILLED },
                    new NotificationBusType[] { NotificationBusType.TOAST, NotificationBusType.CHAT },
                    "minecraft:entity.experience_orb.pickup"
            );

            assertNotEquals(defaultRule.ruleId(), customRule.ruleId());
            assertTrue(customRule.appliesToTopic(OrderNotificationTopic.FILLED));
            assertFalse(customRule.appliesToTopic(OrderNotificationTopic.OUTBID));
            assertTrue(customRule.isChannelEnabled(NotificationBusType.TOAST));
            assertTrue(customRule.isChannelEnabled(NotificationBusType.CHAT));
            assertFalse(customRule.isChannelEnabled(NotificationBusType.SOUND));
        }

        @ParameterizedTest(name = "onlySB={0}, onlyProfile={1} -> {2}")
        @CsvSource(delimiter = '|', value = {
                "false | false | Always",
                "true  | false | OnSkyBlock",
                "false | true  | CurrentProfileOnly",
                "true  | true  | (OnSkyBlock && CurrentProfileOnly)"
        })
        @DisplayName("toRoute composes ORDER_ONLY_ON_SKYBLOCK and ORDER_ONLY_CURRENT_PROFILE guards")
        void toRouteComposesOrderGuards(boolean onlyOnSkyBlock, boolean onlyCurrentProfile, String expectedDescription) {
            OrderNotificationRule rule = new OrderNotificationRule();
            config.setOnlyOnSkyBlock(onlyOnSkyBlock).setOnlyCurrentProfile(onlyCurrentProfile);
            assertEquals(expectedDescription, rule.toRoute(OrderNotificationTopic.OUTBID).routeCondition().describe());
        }

        @Test
        @DisplayName("snapshotSoundHolder freezes sound settings while live SoundHolder getters track mutations")
        void snapshotSoundHolderIsImmutableWhileLiveTracksMutations() {
            config.setMasterSoundVolume(0.5f).setAudioSource(AudioSource.AMBIENT);

            OrderNotificationRule rule = NotificationFixtures.orderRule()
                    .sound("minecraft:block.note_block.pling", 0.8f, 1.4f)
                    .build();

            SoundHolder snapshot = rule.snapshotSoundHolder();

            rule.soundId = "minecraft:entity.experience_orb.pickup";
            rule.soundVolume = 1.0f;
            rule.soundPitch = 0.5f;
            config.setMasterSoundVolume(2.0f).setAudioSource(AudioSource.UI);

            // Snapshot remains frozen at capture values.
            assertEquals("minecraft:block.note_block.pling",
                    assertInstanceOf(SoundRef.ById.class, snapshot.getSoundRef()).rawId().get());
            assertEquals(AudioSource.AMBIENT, snapshot.getAudioSource());
            assertEquals(0.4f, snapshot.getSoundVolume(), 1e-5f);
            assertEquals(1.4f, snapshot.getSoundPitch(), 1e-5f);

            // Live OrderNotificationRule SoundHolder methods reflect the updated values.
            assertEquals("minecraft:entity.experience_orb.pickup",
                    assertInstanceOf(SoundRef.ById.class, rule.getSoundRef()).rawId().get());
            assertEquals(AudioSource.UI, rule.getAudioSource());
            assertEquals(2.0f, rule.getSoundVolume(), 1e-5f);
            assertEquals(0.5f, rule.getSoundPitch(), 1e-5f);
        }

        @Test
        @DisplayName("getTitle, getDescription, and When*Selected reflect configured topics, channels, and enabled state")
        void formatsMetadataAndEvaluatesChannelPredicates() {
            OrderNotificationRule rule = NotificationFixtures.orderRule()
                    .disabled()
                    .topics()
                    .channels()
                    .build();

            assertEquals("(No topics) (Disabled)", rule.getTitle(0).getString());
            assertEquals("No channels", rule.getDescription(0).getString());
            assertFalse(new OrderNotificationRule.WhenChatSelected().shouldShow(Optional.of(rule)));
            assertFalse(new OrderNotificationRule.WhenSoundSelected().shouldShow(Optional.of(rule)));
            assertFalse(new OrderNotificationRule.WhenCommandSelected().shouldShow(Optional.of(rule)));

            rule.enabled = true;
            rule.topics = new OrderNotificationTopic[]{
                    OrderNotificationTopic.OUTBID,
                    OrderNotificationTopic.FILLED
            };
            rule.channels = new NotificationBusType[]{
                    NotificationBusType.CHAT,
                    NotificationBusType.SOUND,
                    NotificationBusType.COMMAND
            };

            assertTrue(rule.getTitle(0).getString().contains(OrderNotificationTopic.OUTBID.getTranslationKey()));
            assertTrue(rule.getTitle(0).getString().contains(OrderNotificationTopic.FILLED.getTranslationKey()));
            assertFalse(rule.getTitle(0).getString().contains("(Disabled)"));
            assertTrue(rule.getDescription(0).getString().startsWith("Channels: "));
            assertTrue(new OrderNotificationRule.WhenChatSelected().shouldShow(Optional.of(rule)));
            assertTrue(new OrderNotificationRule.WhenSoundSelected().shouldShow(Optional.of(rule)));
            assertTrue(new OrderNotificationRule.WhenCommandSelected().shouldShow(Optional.of(rule)));
        }

        @Test
        @DisplayName("WhenPositionTopicSelected shows selfOutbid only when a position topic (COMPETITIVE | MATCHED | OUTBID) is selected")
        void evaluatesPositionTopicCondition() {
            var condition = new OrderNotificationRule.WhenPositionTopicSelected();
            OrderNotificationRule rule = NotificationFixtures.orderRule().topics().build();

            assertFalse(rule.hasPositionTopic());
            assertFalse(condition.shouldShow(Optional.of(rule)));

            rule.topics = new OrderNotificationTopic[]{
                    OrderNotificationTopic.FILLED,
                    OrderNotificationTopic.PARTIALLY_FILLED,
                    OrderNotificationTopic.EXPIRED
            };
            assertFalse(rule.hasPositionTopic());
            assertFalse(condition.shouldShow(Optional.of(rule)));

            for (OrderNotificationTopic positionTopic : new OrderNotificationTopic[]{
                    OrderNotificationTopic.COMPETITIVE,
                    OrderNotificationTopic.MATCHED,
                    OrderNotificationTopic.OUTBID
            }) {
                rule.topics = new OrderNotificationTopic[]{ OrderNotificationTopic.FILLED, positionTopic };
                assertTrue(rule.hasPositionTopic(), () -> "Expected hasPositionTopic for " + positionTopic);
                assertTrue(condition.shouldShow(Optional.of(rule)), () -> "Expected WhenPositionTopicSelected for " + positionTopic);
            }
        }
    }
}
