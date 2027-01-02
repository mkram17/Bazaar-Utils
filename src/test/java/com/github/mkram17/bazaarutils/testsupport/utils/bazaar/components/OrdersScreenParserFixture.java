package com.github.mkram17.bazaarutils.testsupport.utils.bazaar.components;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.utils.bazaar.components.PageOrderParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.List;

/**
 * Scoped per-test static stubbing fixture for {@link PageOrderParser#parse}.
 */
public final class OrdersScreenParserFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private @Nullable MockedStatic<PageOrderParser> parserMock;

    public OrdersScreenParserFixture() {
        this(true);
    }

    private OrdersScreenParserFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull OrdersScreenParserFixture extension() {
        return new OrdersScreenParserFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (parserMock != null) return;
        MockedStatic<PageOrderParser> mock = Mockito.mockStatic(
                PageOrderParser.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.parserMock = mock;
        try {
            stubEmpty();
        } catch (Throwable failure) {
            this.parserMock = null;
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    public @NotNull OrdersScreenParserFixture stubEmpty() {
        return stubEntries(List.of());
    }

    public @NotNull OrdersScreenParserFixture stubEntries(@NotNull ParsedPageOrder... entries) {
        return stubEntries(List.of(entries));
    }

    public @NotNull OrdersScreenParserFixture stubEntries(@NotNull List<ParsedPageOrder> entries) {
        List<ParsedPageOrder> snapshot = List.copyOf(entries);
        requireMock().when(() -> PageOrderParser.parse(
                        Mockito.anyList(),
                        Mockito.anyInt(),
                        Mockito.any(ProfileKey.class),
                        Mockito.anyString(),
                        Mockito.anyBoolean(),
                        Mockito.any(BazaarDataOrigin.OrdersScreen.class)))
                .thenReturn(snapshot);

        return this;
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
        MockedStatic<PageOrderParser> activeMock = parserMock;
        parserMock = null;
        FixtureCleanup.closeSafely(activeMock);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private @NotNull MockedStatic<PageOrderParser> requireMock() {
        if (parserMock == null) {
            throw new IllegalStateException("OrdersScreenParserFixture is not started");
        }

        return parserMock;
    }
}
