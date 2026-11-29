package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.TransactionPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Pre-submit Order Ticket module holding the {@link OrderInfo} currently staged on an open
 * buy-order or sell-offer confirmation screen.
 *
 * <p>Strictly scoped to the pre-wire UI phase ({@link #CONFIRM_FLOW}): cleared automatically
 * whenever the player leaves the confirmation screen (including Escape) or switches profiles,
 * guaranteeing that a present {@link #get()} always reflects an actively open confirmation
 * screen. Once the player clicks Confirm, {@link com.github.mkram17.bazaarutils.data.bazaar.requests.OrderPlaceCapture}
 * promotes the staged ticket across the wire into {@link OrderRequestAPI}.
 */
@Module
public final class TransactionAPI extends BUListener implements ScreenConstrained {
    private static final ScreenMatcher<BazaarScreenType> CONFIRM_FLOW = BazaarScreenMatcher.of(
            BazaarScreenType.BUY_ORDER_CONFIRMATION,
            BazaarScreenType.SELL_OFFER_CONFIRMATION);

    private static final AtomicReference<@Nullable OrderInfo> PENDING = new AtomicReference<>();

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return CONFIRM_FLOW;
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION)
    private void onBuyConfirmationScreen(ContainerLoadedEvent event) {
        ScreenContext context = event.asContext();
        ItemInfo confirmItem = TransactionPageLayout.getConfirmBuyOrderItem(context).orElse(null);
        if (confirmItem == null) {
            clear();
            Util.logMessage("Buy confirmation screen visible but confirm slot did not match (slot13=" + describeConfirmSlot(event) + ")");

            return;
        }

        TransactionConfirmationParser.parseBuyOrder(confirmItem)
                .ifPresentOrElse(
                        info -> {
                            PENDING.set(info);
                            PlayerActionUtil.notifyAll("Buy confirmation captured: %s %dx@%.4f".formatted(
                                    info.getName(), info.getVolume(), info.getPricePerItem()), NotificationType.GUI);
                        },
                        TransactionAPI::clear
                );
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(BazaarScreenType.SELL_OFFER_CONFIRMATION)
    private void onSellConfirmationScreen(ContainerLoadedEvent event) {
        ScreenContext context = event.asContext();
        ItemInfo confirmItem = TransactionPageLayout.getConfirmSellOfferItem(context).orElse(null);
        if (confirmItem == null) {
            clear();
            Util.logMessage("Sell confirmation screen visible but confirm slot did not match (slot13=" + describeConfirmSlot(event) + ")");

            return;
        }

        TransactionConfirmationParser.parseSellOffer(confirmItem)
                .ifPresentOrElse(
                        info -> {
                            PENDING.set(info);
                            PlayerActionUtil.notifyAll("Sell confirmation captured: %s %dx@%.4f".formatted(
                                    info.getName(), info.getVolume(), info.getPricePerItem()), NotificationType.GUI);
                        },
                        TransactionAPI::clear
                );
    }

    @Subscription(priority = Priority.LOW)
    private void onScreenChange(ScreenChangeEvent.Post event) {
        if (event.getNewScreen() == null || !inCorrectScreen()) clear();
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(ProfileChangeEvent ignored) {
        clear();
    }

    /** Returns the {@link OrderInfo} staged on the open confirmation screen, if any. */
    public static Optional<OrderInfo> get() {
        return Optional.ofNullable(PENDING.get());
    }

    private static void clear() {
        OrderInfo value = PENDING.getAndSet(null);
        if (value != null) Util.logMessage("Pending transaction cleared: " + value.getName());
    }

    private static String describeConfirmSlot(ContainerLoadedEvent event) {
        ItemStack stack = event.getContainer().getItem(13);
        if (stack.isEmpty()) return "empty";

        Component name = stack.get(DataComponents.CUSTOM_NAME);

        return "%s name='%s'".formatted(
                stack.getItem(),
                name != null ? Util.stripFormatCodes(name.getString()) : "<none>");
    }
}
