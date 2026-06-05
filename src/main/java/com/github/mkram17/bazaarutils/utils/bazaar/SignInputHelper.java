package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AllOf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.ConfigCondition;
import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.bazaar.book.remote.BazaarApiFetcher;
import com.github.mkram17.bazaarutils.config.util.api.conditions.MethodEquals;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.ProductPageLayout;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarSlots;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.sign.SignManager;
import lombok.Getter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.profile.currency.CurrencyAPI;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

interface SignInputState {
    @NotNull
    ItemInfo inputSign();
}

public abstract class SignInputHelper<T extends SignInputState> extends InputHelper<T> {
    public sealed interface ResolvedInput permits ResolvedInput.Value, ResolvedInput.ItemSearch {
        record Value(@NotNull Number amount) implements ResolvedInput {
            public @NotNull String format() {
                double d = amount.doubleValue();
                if (!Double.isFinite(d)) return "0";

                BigDecimal rounded = BigDecimal.valueOf(d).setScale(1, RoundingMode.HALF_UP);
                if (rounded.remainder(BigDecimal.ONE).signum() == 0) {
                    return rounded.setScale(0, RoundingMode.UNNECESSARY).toPlainString();
                }

                return rounded.toPlainString();
            }
        }

        record ItemSearch(@NotNull String searchTerm) implements ResolvedInput {
            public @NotNull String format() {
                return searchTerm;
            }
        }

        String format();
    }

    /**
     * Wraps the lazily-computed, memoized result of {@link #resolveInput}.
     *
     * <p>On first {@link #get()} call {@code resolveInput} fires and, if it resolved, the result
     * is cached for the lifetime of this container load. A failed resolution is deliberately not
     * cached: market data can land after the first render, and freezing that miss would leave the
     * button showing — and the sign filled with — a value that never recovers.
     */
    protected class WorkingValue {
        private final T state;

        @Nullable
        private ResolvedInput resolved;

        WorkingValue(@NotNull T state) {
            this.state = state;
        }

        public @Nullable Optional<ResolvedInput> get() {
            if (resolved == null) resolved = resolveInput(state).orElse(null);

            return Optional.ofNullable(resolved);
        }
    }

    @Getter
    @NotNull
    protected BazaarSlots.BazaarSlot inputSignRef;

    @Nullable
    private WorkingValue workingValue;

    public SignInputHelper(@NotNull String name, @NotNull BazaarSlots.BazaarSlot inputSignRef) {
        super(name);
        this.inputSignRef = inputSignRef;
    }

    protected @NotNull Optional<ItemInfo> getInputSign(@NotNull Container inventory) {
        return inputSignRef.query(inventory).first(inventory);
    }

    /**
     * Returns the live {@link WorkingValue} for this container load, rebuilding whenever
     * {@code state} changes across container reloads.
     */
    protected @NotNull WorkingValue getWorkingValue(@NotNull T state) {
        if (workingValue == null || workingValue.state != state) {
            workingValue = createWorkingValue(state);
        }

        return workingValue;
    }

    /**
     * Factory method for subclasses that need custom step/clamp logic for scroll.
     * The default implementation returns a plain {@link WorkingValue} backed by
     * {@link #resolveInput}.
     */
    protected @NotNull WorkingValue createWorkingValue(@NotNull T state) {
        return new WorkingValue(state);
    }

    /**
     * The working value as the button's stack-size overlay, or blank while it cannot be resolved —
     * a button showing nothing reads better than one showing a placeholder that isn't a real amount.
     */
    protected @NotNull String formatWorkingValue(@NotNull T state) {
        return getWorkingValue(state).get().map(ResolvedInput::format).orElse("");
    }

    @Override
    protected void onStateReset() {
        workingValue = null;
    }

    @Override
    protected void resetState() {
        workingValue = null;
        super.resetState();
    }

    @Override
    protected void handleAction(T state, Runnable resetState) {
        Optional<ResolvedInput> input = getWorkingValue(state).get();

        // Opening a sign we have nothing to type into it just strands the player on it.
        if (input.isEmpty()) {
            Util.logMessage("Cannot handle action for " + name + ", input could not be resolved.");

            return;
        }

        ContainerManager.clickSlot(state.inputSign().slotIndex(), 0);

        SignManager.runOnNextSignOpen(_ -> {
            SignManager.setSignText(input.get().format(), true);

            resetState.run();

            return Result.CONSUMED;
        });
    }

    protected abstract Optional<ResolvedInput> resolveInput(@NotNull T state);

    public abstract static class TransactionAmount extends SignInputHelper<TransactionAmount.TransactionState> {
        public record TransactionState(
                @NotNull
                Double purse,

                @NotNull
                ProductInfo productInfo,

                @NotNull
                ItemInfo productItem,

                @NotNull
                ItemInfo inputSign,

                @NotNull
                Inventory playerInventory,

                @NotNull
                Container container,

                @NotNull
                AbstractContainerScreen<ChestMenu> containerScreen
        ) implements SignInputState {
        }

        public enum AmountStrategy {
            FIXED,
            MAX,
        }

        /**
         * The prospect with which to resolve the output value.
         */
        protected abstract AmountStrategy getAmountStrategy();

        public static final class WhenFixedStrategy extends MethodEquals<TransactionAmount, AmountStrategy> {
            public WhenFixedStrategy() {
                super(TransactionAmount.class, TransactionAmount::getAmountStrategy, AmountStrategy.FIXED);
            }
        }

        @Override
        protected Optional<TransactionState> makeState(ContainerLoadedEvent event) {
            Container container = event.getContainer();

            Optional<ItemInfo> inputSign = getInputSign(container);
            if (inputSign.isEmpty()) return Optional.empty();

            Optional<ItemInfo> productItem = ScreenManager.getInstance()
                    .findBack(BazaarScreenType.PRODUCT_PAGE)
                    .flatMap(ProductPageLayout::getDisplayItem);

            if (productItem.isEmpty()) return Optional.empty();

            Optional<ProductInfo> productInfo = ScreenManager.getInstance()
                    .findBack(BazaarScreenType.PRODUCT_PAGE)
                    .flatMap(ProductPageLayout::getDisplayProductInfo);

            if (productInfo.isEmpty()) return Optional.empty();

            double purse = CurrencyAPI.INSTANCE.getPurse();

            Optional<Inventory> playerInventory = Optional.of(Minecraft.getInstance())
                    .flatMap(client -> Optional.ofNullable(client.player))
                    .map(LocalPlayer::getInventory);

            if (playerInventory.isEmpty()) return Optional.empty();

            return Optional.of(new TransactionState(purse, productInfo.get(), productItem.get(), inputSign.get(), playerInventory.get(), container, event.getScreen()));
        }

        public TransactionAmount(@NotNull String name, @NotNull BazaarSlots.BazaarSlot inputSignRef) {
            super(name, inputSignRef);
        }

        @Override
        protected String getButtonItemStackSize(TransactionState state) {
            return formatWorkingValue(state);
        }

        @Override
        protected Optional<ResolvedInput> resolveInput(TransactionState state) {
            OptionalInt amount = switch (getAmountStrategy()) {
                case MAX -> computeMaxValue(state);
                case FIXED -> OptionalInt.of(computeFixedValue(state));
            };

            return amount.isPresent()
                    ? Optional.of(new ResolvedInput.Value(amount.getAsInt()))
                    : Optional.empty();
        }

        protected abstract int computeFixedValue(@NotNull TransactionState state);

        protected abstract OptionalInt computeMaxValue(@NotNull TransactionState state);
    }

    public abstract static class TransactionCost extends SignInputHelper<TransactionCost.TransactionState> {
        public record TransactionState(
                @NotNull
                ProfileKey key,

                @NotNull
                ProductInfo productInfo,

                @NotNull
                ItemInfo inputSign,

                @NotNull
                Container container,

                @NotNull
                AbstractContainerScreen<ChestMenu> screen
        ) implements SignInputState {
        }

        /**
         * The prospect with which to resolve the output value.
         */
        protected abstract PricingPosition getPricingPosition();

        public static final class WhenCompetitivePosition extends MethodEquals<TransactionCost, PricingPosition> {
            public WhenCompetitivePosition() {
                super(TransactionCost.class, TransactionCost::getPricingPosition, PricingPosition.COMPETITIVE);
            }

            public static final class AndAdvancedMode extends AllOf {
                @Override
                @SuppressWarnings("unchecked")
                protected Class<? extends ConfigCondition>[] conditions() {
                    return new Class[] {
                            WhenCompetitivePosition.class,
                            AdvancedConfigurationMode.class
                    };
                }
            }
        }

        /** Whether this button treats own top-of-book orders as external competitors when computing COMPETITIVE price. */
        protected abstract boolean isSelfOutbid();

        /**
         * Assumed market price per item when the Bazaar book has no orders.
         * Treated as a hypothetical top-of-book and passed through
         * {@link PricingPosition#adjust} — the actual sign value is offset and
         * clamped to the bid/ask window anchored at this price.
         * Clamped to at least {@link PriceInfo#MINIMUM_PRICE} at runtime.
         */
        protected abstract double getEmptyMarketPrice();

        protected @NotNull Optional<ProductInfo> getItemProductInfo(@NotNull ItemInfo inputSign) {
            return ScreenManager.getInstance()
                    .findBack(BazaarScreenType.PRODUCT_PAGE)
                    .flatMap(ProductPageLayout::getDisplayProductInfo);
        }

        @Override
        protected Optional<TransactionState> makeState(ContainerLoadedEvent event) {
            Container container = event.getContainer();

            ProfileKey key = ProfileKey.current().orElse(null);
            if (key == null) {
                Util.logMessage("%s skipped — profile data not loaded yet".formatted(this.name));
                return Optional.empty();
            }

            Optional<ItemInfo> inputSign = getInputSign(container);
            if (inputSign.isEmpty()) return Optional.empty();

            Optional<ProductInfo> productInfo = getItemProductInfo(inputSign.get());
            if (productInfo.isEmpty()) return Optional.empty();

            return Optional.of(new TransactionState(key, productInfo.get(), inputSign.get(), container, event.getScreen()));
        }

        public TransactionCost(@NotNull String name, @NotNull BazaarSlots.BazaarSlot inputSignRef) {
            super(name, inputSignRef);
        }

        @Override
        protected String getButtonItemStackSize(TransactionState state) {
            return formatWorkingValue(state);
        }

        @Override
        protected Optional<ResolvedInput> resolveInput(TransactionState state) {
            var storage = UserOrdersStorage.orders(state.key());

            OptionalDouble price = PriceInfo.priceForPosition(
                    state.productInfo().getProductId(),
                    getTransactionType(),
                    getPricingPosition(),
                    storage,
                    isSelfOutbid());

            if (price.isEmpty()) {
                // Before the first API snapshot lands, defer rather than caching emptyMarketPrice.
                if (!BazaarApiFetcher.hasAppliedSnapshot()) {
                    return Optional.empty();
                }

                double market = Math.max(PriceInfo.MINIMUM_PRICE, getEmptyMarketPrice());
                double fallback = getPricingPosition().adjust(market, getTransactionType());
                Util.logMessage("%s.resolveInput: book empty for %s %s @ %s — using fallback price %.1f"
                        .formatted(name, state.productInfo().getProductId(), getTransactionType(), getPricingPosition(), fallback));

                return Optional.of(new ResolvedInput.Value(fallback));
            }

            return Optional.of(new ResolvedInput.Value(price.getAsDouble()));
        }
    }

    public abstract static class TransactionFlip extends TransactionCost {
        public TransactionFlip(@NotNull String name, @NotNull BazaarSlots.BazaarSlot inputSignRef) {
            super(name, inputSignRef);
        }

        @Override
        protected Optional<ProductInfo> getItemProductInfo(ItemInfo inputSign) {
            var result = HandledOrderAPI.getForOptions()
                    .flatMap(OrderInfo::of)
                    .map((info) -> (ProductInfo) info);

            if (result.isEmpty()) PlayerActionUtil.notifyAll("Flip helper found no current order selected in data layer — price will be unavailable", NotificationType.FEATURE);

            return result;
        }
    }
}