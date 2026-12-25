package com.github.mkram17.bazaarutils.testsupport.data;

import com.github.mkram17.bazaarutils.data.TransactionAPI;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser.ParsedConfirmation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.Optional;

/**
 * Single-responsibility fixture isolating static {@link TransactionAPI} lookups so placement-capture
 * tests can stub staged confirmation submissions declaratively.
 */
public final class TransactionApiFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private @Nullable ParsedConfirmation.Submitted stagedSubmission;

    private @Nullable MockedStatic<TransactionAPI> apiMock;

    public TransactionApiFixture() {
        this(true);
    }

    private TransactionApiFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull TransactionApiFixture extension() {
        return new TransactionApiFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (apiMock != null) return;
        stagedSubmission = null;
        MockedStatic<TransactionAPI> mock = Mockito.mockStatic(
                TransactionAPI.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        mock.when(TransactionAPI::get).thenAnswer(invocation -> Optional.ofNullable(stagedSubmission));
        this.apiMock = mock;
    }

    public @NotNull TransactionApiFixture setSubmitted(@Nullable ParsedConfirmation.Submitted submitted) {
        this.stagedSubmission = submitted;
        return this;
    }

    public @NotNull TransactionApiFixture clearSubmitted() {
        this.stagedSubmission = null;
        return this;
    }

    public @NotNull MockedStatic<TransactionAPI> mock() {
        if (apiMock == null) {
            throw new IllegalStateException("TransactionApiFixture is not started");
        }
        return apiMock;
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
        MockedStatic<TransactionAPI> activeMock = apiMock;
        apiMock = null;
        stagedSubmission = null;
        if (activeMock != null && !activeMock.isClosed()) {
            activeMock.close();
        }
    }
}
