package com.github.mkram17.bazaarutils.core.lifecycle;

import com.github.mkram17.bazaarutils.testsupport.utils.logging.RecordingBazaarUtilsLogger;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;

import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Tag("unit")
@DisplayName("FlushableIO")
class FlushableIOTest {
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    @Test
    void delegatesOnClientStoppingToFlush() {
        AtomicInteger calls = new AtomicInteger();
        FlushableIO io = FlushableIO.of("sample-io", calls::incrementAndGet);

        assertEquals("sample-io", io.ioName());
        assertTrue(io.captureShutdownErrors());

        io.onClientStopping(mock(Minecraft.class));
        assertEquals(1, calls.get());
        playerChat.assertNoErrors();
    }

    @Test
    void reportsSilentErrorWithQualifiedErrorSourceWhenCaptureEnabled() {
        var recorder = new RecordingBazaarUtilsLogger();
        var boom = new IllegalStateException("disk full");
        FlushableIO io = FlushableIO.of("config", () -> {
            throw boom;
        });

        io.flushSafely(recorder.logger());

        var err = playerChat.assertError(PlayerChatFixture.ErrorKind.SILENT, ErrorSource.of("io/shutdown_flush").with("config"));
        assertSame(boom, err.cause());
        assertTrue(err.message().contains("config"));
        assertNotNull(err.report());
    }

    @Test
    void logsOnlyWithoutRecursiveErrorReportWhenCaptureDisabled() {
        var recorder = new RecordingBazaarUtilsLogger();
        var boom = new IllegalStateException("drain boom");
        FlushableIO io = FlushableIO.of("off-heap-storage", false, () -> {
            throw boom;
        });

        assertFalse(io.captureShutdownErrors());
        io.flushSafely(recorder.logger());

        playerChat.assertNoErrors();
        var logged = recorder.assertErrorContaining("off-heap-storage");
        assertSame(boom, logged.throwable());
    }
}
