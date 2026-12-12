package com.github.mkram17.bazaarutils.utils;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UtilErrorNotificationTest {
    private static final String SOURCE_KEY = UtilErrorNotificationTest.class.getSimpleName();

    private BazaarUtilsLogger logger;
    private MockedStatic<PlayerChat> delivery;
    private final Throwable cause = new IllegalStateException("Connection reset");

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void setUp() {
        logger = mock(BazaarUtilsLogger.class);
        delivery = mockStatic(PlayerChat.class);
        delivery.when(() -> PlayerChat.error(any(), anyString(), anyString(), any())).thenCallRealMethod();
        delivery.when(PlayerChat::areErrorNotificationsDisabled).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        delivery.close();
    }

    @Test
    void everyRepeatedErrorIsLoggedBeforeItsChatMessageIsCoalesced() {
        var messages = IntStream.rangeClosed(1, 20)
                .mapToObj(count -> "Fetch failure (failures=" + count + ")")
                .toList();
        for (String message : messages) PlayerChat.error(logger, SOURCE_KEY, message, cause);

        assertEquals(messages, loggedMessages(20));
        delivery.verify(() -> PlayerChat.sendErrorMessage(
                eq(SOURCE_KEY), any(Component.class)), times(20));
    }

    @Test
    void disablingChatNotificationsStillLogsEveryError() {
        delivery.when(PlayerChat::areErrorNotificationsDisabled).thenReturn(true);
        PlayerChat.error(logger, SOURCE_KEY, "First failure", cause);
        PlayerChat.error(logger, SOURCE_KEY, "Second failure", cause);

        assertEquals(List.of("First failure", "Second failure"), loggedMessages(2));
        delivery.verify(() -> PlayerChat.sendErrorMessage(anyString(), any(Component.class)), never());
    }

    @Test
    void failedChatDispatchStillLeavesTheOriginalErrorInTheLog() {
        delivery.when(() -> PlayerChat.sendErrorMessage(anyString(), any(Component.class)))
                .thenThrow(new IllegalStateException("Client unavailable"));

        assertThrows(IllegalStateException.class, () -> PlayerChat.error(logger, SOURCE_KEY, "Fetch failure", cause));
        assertEquals(List.of("Fetch failure"), loggedMessages(1));
    }

    private List<String> loggedMessages(int count) {
        var messages = ArgumentCaptor.forClass(String.class);
        verify(logger, times(count)).error(messages.capture(), eq(cause));
        return messages.getAllValues();
    }
}
