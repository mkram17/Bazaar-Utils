package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderRequestBufferFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;

import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.Instant;

/** Shared headless-runtime fixture stack for Bazaar order-request capture tests. */
@Tag("integration")
@Tag("headless-runtime")
public abstract class OrderCaptureTestBase {
    protected static final long BASE_TIME_MS = 1_000_000_000L;

    protected final @NotNull MutableClock clock = MutableClock.at(Instant.ofEpochMilli(BASE_TIME_MS));

    @Order(1)
    @RegisterExtension
    protected final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    protected final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @Order(3)
    @RegisterExtension
    protected final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    @Order(4)
    @RegisterExtension
    protected final OrderRequestBufferFixture outbox = OrderRequestBufferFixture.extension(clock::millis, orderStore);

    @Order(5)
    @RegisterExtension
    protected final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @Order(6)
    @RegisterExtension
    protected final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    protected @NotNull ProfileKey activeProfile() {
        return profileSession.requireActiveProfile();
    }

    protected @NotNull ScreenContext openScreen(@NotNull StubContainer container, @NotNull BazaarScreenType screenType) {
        return screenFixture.setCurrentScreen(container.asContainerScreen(), screenType);
    }
}
