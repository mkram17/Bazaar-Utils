package com.github.mkram17.bazaarutils.testsupport.data.stored;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.AdditionalAnswers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory fake backing {@link UserOrdersStorage} for isolated tests.
 *
 * <p>Supports both imperative {@code try (var store = new InMemoryOrderStore())} usage and
 * declarative JUnit 5 {@code @RegisterExtension} usage via {@link #extension()}.
 */
public final class InMemoryOrderStore implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final Map<ProfileKey, List<Order>> ordersByProfile = new LinkedHashMap<>();
    private final AtomicLong storageVersion = new AtomicLong(0L);
    private final GenerationKeyed.Counter generation = GenerationKeyed.counter();

    private @Nullable MockedStatic<UserOrdersStorage> userOrdersMock;

    public InMemoryOrderStore() {
        start();
    }

    private InMemoryOrderStore(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull InMemoryOrderStore extension() {
        return new InMemoryOrderStore(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (userOrdersMock != null) return;

        MockedStatic<UserOrdersStorage> mock = Mockito.mockStatic(
                UserOrdersStorage.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.userOrdersMock = mock;
        try {
            mock.when(UserOrdersStorage::generation)
                    .thenAnswer(invocation -> Generation.of(generation));
            mock.when(() -> UserOrdersStorage.orders(Mockito.any()))
                    .thenAnswer(AdditionalAnswers.<List<Order>, ProfileKey>answer(this::orders));
            mock.when(() -> UserOrdersStorage.active(Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(this::activeOrders));
            mock.when(UserOrdersStorage::knownProfiles)
                    .thenAnswer(invocation -> Set.copyOf(ordersByProfile.keySet()));
            mock.when(UserOrdersStorage::allKnown)
                    .thenAnswer(invocation -> snapshotAllKnown());
            mock.when(() -> UserOrdersStorage.apply(Mockito.any(), Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(this::applyStorageOp));
            mock.when(() -> UserOrdersStorage.findById(Mockito.any(), Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(Order::findById));
        } catch (Throwable failure) {
            this.userOrdersMock = null;
            if (!mock.isClosed()) mock.close();
            throw failure;
        }
    }

    public @NotNull InMemoryOrderStore seed(@NotNull ProfileKey key, @NotNull Order... orders) {
        seed(key, List.of(orders));
        return this;
    }

    public @NotNull InMemoryOrderStore seed(@NotNull ProfileKey key, @NotNull List<Order> orders) {
        ordersByProfile.put(key, List.copyOf(orders));
        storageVersion.incrementAndGet();
        generation.bump();
        return this;
    }

    public @NotNull List<Order> orders(@NotNull ProfileKey key) {
        return List.copyOf(ordersByProfile.getOrDefault(key, List.of()));
    }

    public long version() {
        return storageVersion.get();
    }

    public @NotNull InMemoryOrderStore clear() {
        ordersByProfile.clear();
        storageVersion.set(0L);
        generation.bump();
        return this;
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        clear();
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        MockedStatic<UserOrdersStorage> mock = userOrdersMock;
        userOrdersMock = null;
        try {
            FixtureCleanup.closeSafely(mock);
        } finally {
            clear();
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private @NotNull List<Order> activeOrders(@NotNull ProfileKey key) {
        return orders(key).stream().filter(Order::isActionable).toList();
    }

    private @NotNull Map<ProfileKey, List<Order>> snapshotAllKnown() {
        Map<ProfileKey, List<Order>> snapshot = new LinkedHashMap<>();
        ordersByProfile.forEach((profileKey, list) -> snapshot.put(profileKey, List.copyOf(list)));
        return Collections.unmodifiableMap(snapshot);
    }

    private @NotNull List<Order> applyStorageOp(
            @NotNull ProfileKey key,
            @NotNull UserOrdersStorage.StorageOp operation
    ) {
        List<Order> current = ordersByProfile.getOrDefault(key, List.of());
        List<Order> transformed = operation.apply(new ArrayList<>(current));
        List<Order> filtered = List.copyOf(transformed.stream().filter(Order::isActionable).toList());
        ordersByProfile.put(key, filtered);
        storageVersion.incrementAndGet();
        generation.bump();
        return filtered;
    }
}
