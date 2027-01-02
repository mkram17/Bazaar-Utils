package com.github.mkram17.bazaarutils.data.bazaar.sources;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.conversions.BazaarConversionsFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderRequestBufferFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderResolutionAuditFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;

import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.Instant;
import java.util.List;

/** Shared headless-runtime fixture stack for Bazaar chat, GUI, and lifecycle data-source tests. */
@Tag("integration")
@Tag("headless-runtime")
public abstract class OrderDataSourceTestBase {
    protected static final long BASE_TIME_MS = 1_000_000_000L;

    protected final @NotNull MutableClock clock = MutableClock.at(Instant.ofEpochMilli(BASE_TIME_MS));

    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    protected final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    protected final BazaarDataRegistryFixture registry = BazaarDataRegistryFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    protected final OrderResolutionAuditFixture audit = OrderResolutionAuditFixture.extension(clock::millis);

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    protected final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    @org.junit.jupiter.api.Order(5)
    @RegisterExtension
    protected final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    @org.junit.jupiter.api.Order(6)
    @RegisterExtension
    protected final ProfileSessionFixture profile = ProfileSessionFixture.extension(minecraft);

    @org.junit.jupiter.api.Order(7)
    @RegisterExtension
    protected final OrderRequestBufferFixture outbox = OrderRequestBufferFixture.extension(clock::millis, orderStore);

    @org.junit.jupiter.api.Order(8)
    @RegisterExtension
    protected final BazaarScreenFixture screen = BazaarScreenFixture.extension();

    @org.junit.jupiter.api.Order(9)
    @RegisterExtension
    protected final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @org.junit.jupiter.api.Order(10)
    @RegisterExtension
    protected final BazaarConversionsFixture conversions = BazaarConversionsFixture.extension();

    protected @NotNull ProfileKey activeProfile() {
        return profile.requireActiveProfile();
    }

    protected @NotNull List<Order> orders() {
        return orderStore.orders(activeProfile());
    }

    protected void seedOrders(@NotNull Order... orders) {
        orderStore.seed(activeProfile(), orders);
    }

    protected void registerProduct(@NotNull String productId, @NotNull String displayName) {
        conversions.seed(productId, displayName);
        registry.getOrCreate(productId);
    }

    protected void submitRequest(@NotNull OrderRequest<?> request) {
        outbox.submit(activeProfile(), request);
    }
}
