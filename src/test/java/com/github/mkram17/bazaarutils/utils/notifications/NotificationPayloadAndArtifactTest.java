package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.notifications.NotificationFixtures;

import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("Notification payloads, keys, and artifacts")
class NotificationPayloadAndArtifactTest {
    private static final ProfileKey TEST_PROFILE = RequestFixtures.profile("Pear");

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(NotificationBusType.class)
    @DisplayName("maps every NotificationBusType to a unique BusPayload.Key in Key.all()")
    void keyBijectionCoversAllBusTypes(NotificationBusType busType) {
        BusPayload.Key<?> key = BusPayload.Key.forBusType(busType);
        assertEquals(busType, key.busType());
        assertTrue(BusPayload.Key.all().contains(key));
        assertEquals(NotificationBusType.values().length, BusPayload.Key.all().size());
    }

    @ParameterizedTest(name = "\"{0}\" -> \"{1}\" (deliverable={2})")
    @CsvSource(delimiter = '|', nullValues = {"<empty>"}, value = {
            "///bz                      | bz            | true",
            "/ / bz                     | bz            | true",
            "/bz §fHard Stone           | bz Hard Stone | true",
            "   /                       | <empty>       | false"
    })
    @DisplayName("canonicalizes BusPayload.Command and rejects blank commands")
    void canonicalizesCommandPayload(String raw, String expected, boolean deliverable) {
        String expectedValue = expected == null ? "" : expected;
        BusPayload.Command payload = new BusPayload.Command(raw);
        assertEquals(expectedValue, payload.normalizedCommand());
        assertEquals(deliverable, payload.isDeliverable());
    }

    @Test
    @DisplayName("strips formatting codes and illegal control characters from BusPayload.Command")
    void stripsControlCharsFromCommand() {
        assertEquals("bz Hard Stone", new BusPayload.Command("/bz §fHard Stone\n").normalizedCommand());
        assertEquals("bzfoo", new BusPayload.Command("/bz\r\nfoo").normalizedCommand());
        assertEquals("bzbar", new BusPayload.Command("/bz\0bar").normalizedCommand());
        assertEquals("bz", new BusPayload.Command("  ///bz   ").normalizedCommand());
    }

    @ParameterizedTest(name = "title=\"{0}\", body=\"{1}\" -> deliverable={2}")
    @CsvSource(delimiter = '|', value = {
            "  Alert  |  body  | true",
            "   ''    |  body  | true",
            "  Alert  |  ''    | true",
            "   ''    |  ''    | false"
    })
    @DisplayName("strips whitespace from BusPayload.Os fields and checks deliverability")
    void normalizesOsPayload(String rawTitle, String rawBody, boolean expectedDeliverable) {
        BusPayload.Os payload = new BusPayload.Os(rawTitle, rawBody, BusPayload.Os.Urgency.NORMAL);
        assertEquals(rawTitle.strip(), payload.title());
        assertEquals(rawBody.strip(), payload.body());
        assertEquals(expectedDeliverable, payload.isDeliverable());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Test
    @DisplayName("enforces artifact batchSize >= 1, tracks presentKeys, and rejects key mismatch")
    void artifactEnforcesBatchSizeAndKeyConsistency() {
        NotificationSubject sub = NotificationFixtures.subject(OrderNotificationTopic.OUTBID)
                .batchKey("k1")
                .profile(TEST_PROFILE)
                .label("outbid")
                .build();
        assertThrows(IllegalArgumentException.class,
                () -> NotificationArtifact.builder(sub, 0).build());

        assertThrows(IllegalArgumentException.class, () -> {
            BusPayload.Key rawKey = BusPayload.Key.OS;
            NotificationArtifact.builder(sub, 1)
                    .put(rawKey, new BusPayload.Chat(Component.literal("wrong")));
        });

        NotificationArtifact artifact = NotificationArtifact.builder(sub, 2)
                .put(BusPayload.Key.CHAT, new BusPayload.Chat(Component.literal("hello")))
                .build();
        assertTrue(artifact.isBatched());
        assertFalse(artifact.isEmpty());
        assertEquals(Set.of(BusPayload.Key.CHAT), artifact.presentKeys());
        assertTrue(artifact.payload(BusPayload.Key.OS).isEmpty());
    }

    @Test
    @DisplayName("order topics default to Always condition")
    void orderTopicsDefaultToAlwaysCondition() {
        for (OrderNotificationTopic topic : OrderNotificationTopic.values()) {
            assertEquals("Always", topic.condition().describe());
        }

        NotificationRoute filledRoute = NotificationRoute.builder(OrderNotificationTopic.FILLED)
                .enableBus(NotificationBusType.CHAT)
                .build();
        assertEquals("Always", filledRoute.routeCondition().describe());
    }
}
