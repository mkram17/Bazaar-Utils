package com.github.mkram17.bazaarutils.testsupport.data.stored;

import com.github.mkram17.bazaarutils.data.stored.ErrorReportStorage;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump;
import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * Recording fixture isolating static {@link ErrorReportStorage#store(DiagnosticKey, String, String)}
 * calls so tests never write error report markdown files to disk.
 */
public final class ErrorReportStorageFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final List<StoredCall> captured = new CopyOnWriteArrayList<>();
    private final AtomicInteger sequence = new AtomicInteger();

    private @Nullable MockedStatic<ErrorReportStorage> storageMock;
    private @Nullable Path directory;

    private ErrorReportStorageFixture(@Nullable Path directory) {
        this.directory = directory;
    }

    public static @NotNull ErrorReportStorageFixture extension() {
        return new ErrorReportStorageFixture(null);
    }

    public static @NotNull ErrorReportStorageFixture extension(@NotNull Path directory) {
        return new ErrorReportStorageFixture(directory);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (storageMock != null) return;

        clear();
        MockedStatic<ErrorReportStorage> mock = Mockito.mockStatic(
                ErrorReportStorage.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.storageMock = mock;
        try {
            wireRecordingAnswers(mock);
        } catch (Throwable failure) {
            this.storageMock = null;
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    public void setDirectory(@NotNull Path directory) {
        this.directory = directory;
    }

    public @NotNull List<StoredCall> captured() {
        return List.copyOf(captured);
    }

    public void clear() {
        captured.clear();
        sequence.set(0);
    }

    public void assertCount(int expected) {
        assertEquals(expected, captured.size(),
                () -> "Expected " + expected + " ErrorReportStorage.store call(s) but recorded: " + captured);
    }

    public @NotNull MockedStatic<ErrorReportStorage> mock() {
        if (storageMock == null) {
            throw new IllegalStateException("ErrorReportStorageFixture is not started");
        }

        return storageMock;
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        MockedStatic<ErrorReportStorage> activeMock = storageMock;
        storageMock = null;
        clear();
        FixtureCleanup.closeSafely(activeMock);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private void wireRecordingAnswers(@NotNull MockedStatic<ErrorReportStorage> mock) {
        mock.when(() -> ErrorReportStorage.store(any(), anyString(), anyString()))
                .thenAnswer(invocation -> {
                    DiagnosticKey sourceKey = invocation.getArgument(0, DiagnosticKey.class);
                    String summary = invocation.getArgument(1, String.class);
                    String markdown = invocation.getArgument(2, String.class);
                    captured.add(new StoredCall(sourceKey, summary, markdown));

                    String id = "report-" + sequence.incrementAndGet();
                    Path baseDir = directory != null ? directory : Path.of(".");

                    return new CapturedDump(
                            id,
                            CapturedDump.Kind.ERROR,
                            sourceKey,
                            summary,
                            1_000L,
                            markdown.length(),
                            baseDir.resolve(id + ".md"));
                });
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public record StoredCall(
            @NotNull DiagnosticKey sourceKey,
            @NotNull String summary,
            @NotNull String fencedMarkdown
    ) {}
}
