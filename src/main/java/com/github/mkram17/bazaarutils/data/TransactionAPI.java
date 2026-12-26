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
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser.ParsedConfirmation;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarSlots;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.SlotLookup;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Pre-submit Order Ticket module holding the {@link ParsedConfirmation.Submitted} currently staged
 * on an open buy-order or sell-offer confirmation screen (including drafts carrying client UI
 * rejection hints).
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

    private static final AtomicReference<ParsedConfirmation.@Nullable Submitted> PENDING = new AtomicReference<>();

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return CONFIRM_FLOW;
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(BazaarScreenType.BUY_ORDER_CONFIRMATION)
    private void onBuyConfirmationScreen(@NotNull ContainerLoadedEvent event) {
        handleConfirmationScreen(event, TransactionType.Side.BUY);
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(BazaarScreenType.SELL_OFFER_CONFIRMATION)
    private void onSellConfirmationScreen(@NotNull ContainerLoadedEvent event) {
        handleConfirmationScreen(event, TransactionType.Side.SELL);
    }

    private static void handleConfirmationScreen(@NotNull ContainerLoadedEvent event, @NotNull TransactionType.Side side) {
        ItemStack carried = event.getScreen().getMenu().getCarried();
        if (!carried.isEmpty()) {
            clear();
            Util.logMessage("Ignoring %s confirmation container load with item on cursor (carried=%s)"
                    .formatted(side, describeStack(carried)));

            return;
        }

        BazaarSlots.BazaarSlot expectedSlot = side == TransactionType.Side.BUY
                ? BazaarSlots.BUY_ORDER.CONFIRM_BUY_ORDER.slot
                : BazaarSlots.SELL_OFFER.CONFIRM_SELL_OFFER.slot;
        Container container = event.getContainer();
        ItemInfo confirmItem = SlotLookup.getInventoryItem(container, expectedSlot).orElse(null);

        if (confirmItem == null) {
            clear();
            reportMissingConfirmSlot(side, expectedSlot, container, carried);

            return;
        }

        switch (TransactionConfirmationParser.parse(side, confirmItem)) {
            case ParsedConfirmation.Submitted submitted -> {
                PENDING.set(submitted);
                PlayerActionUtil.notifyAll("%s confirmation captured: %s".formatted(
                        side, submitted.describe()), NotificationType.GUI);
            }
            case ParsedConfirmation.Malformed ignored -> clear();
        }
    }

    @Subscription(priority = Priority.LOW)
    private void onScreenChange(@NotNull ScreenChangeEvent.Post event) {
        if (event.getNewScreen() == null || !inCorrectScreen()) {
            clear();
        }
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(@NotNull ProfileChangeEvent ignored) {
        clear();
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(@NotNull ServerDisconnectEvent ignored) {
        clear();
    }

    /** Returns the {@link ParsedConfirmation.Submitted} staged on the open confirmation screen, if any. */
    public static @NotNull Optional<ParsedConfirmation.Submitted> get() {
        return Optional.ofNullable(PENDING.get());
    }

    private static void clear() {
        ParsedConfirmation.Submitted value = PENDING.getAndSet(null);
        if (value != null) Util.logMessage("Pending transaction cleared: " + value.name());
    }

    private static void reportMissingConfirmSlot(
            @NotNull TransactionType.Side side, @NotNull BazaarSlots.BazaarSlot expectedSlot, @NotNull Container container, @NotNull ItemStack carried) {
        ItemInfo rawSlot = expectedSlot.ref().query(container).first(container).orElse(null);
        if (rawSlot != null && TransactionConfirmationParser.isInvalidConfirmationLore(rawSlot)) {
            Util.logMessage("%s confirmation screen shows invalid/rejected order at slot#%d: %s"
                    .formatted(side, rawSlot.slotIndex(), describeSlot(rawSlot)));

            return;
        }

        Util.logMessage("%s confirmation screen visible but confirm slot did not match (rawSlot=%s carried=%s)"
                .formatted(side, describeSlot(rawSlot), describeStack(carried)));
    }

    private static @NotNull String describeSlot(@Nullable ItemInfo item) {
        if (item == null || item.isEmpty()) return "<empty>";

        String lore = LoreParser.lines(item.itemStack()).stream()
                .map(Component::getString)
                .collect(Collectors.joining(" | "));

        return "slot#" + item.slotIndex() + " [" + describeStack(item.itemStack()) + "] lore=[" + lore + "]";
    }

    private static @NotNull String describeStack(@NotNull ItemStack stack) {
        return stack.isEmpty() ? "<empty>" : stack.getHoverName().getString();
    }
}
