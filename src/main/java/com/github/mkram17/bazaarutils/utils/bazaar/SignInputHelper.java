package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AllOf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.ConfigCondition;
import com.github.mkram17.bazaarutils.config.util.api.conditions.MethodEquals;
import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.sources.remote.ApiSnapshotDataSource;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SignTriggerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.ProductLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.sign.SignManager;
import lombok.Getter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.profile.currency.CurrencyAPI;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

@NullMarked
public abstract class SignInputHelper<T extends SignInputHelper.SignInputState> extends InputHelper<T> {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(SignInputHelper.class);

    @Getter
    protected final transient SignTriggerLayout layout;

    private transient @Nullable WorkingValue workingValue;

    protected SignInputHelper(String name, SignTriggerLayout layout) {
        super(name);
        this.layout = layout;
    }

    @Override
    protected void onStateChanged(@Nullable T next) {
        workingValue = null;
    }

    @Override
    protected void handleAction(T state, ContainerAction action, Runnable resetState) {
        Optional<ResolvedInput> input = getWorkingValue(state).get();

        // Opening a sign we have nothing to type into it just strands the player on it.
        if (input.isEmpty()) {
            LOG.warn("Cannot handle action for {}, input could not be resolved.", name);
            return;
        }

        String formatted = input.get().format();
        ContainerManager.leftClick(state.inputSign().slotIndex());

        SignManager.onNextSignOpen(layout.getSignLayout(), sign -> {
            SignManager.setSignText(sign, formatted, true);
            resetState.run();
        });
    }

    protected abstract Optional<ResolvedInput> resolveInput(T state);

    /** Pull-only generation invalidating {@link WorkingValue} when upstream inputs change. */
    protected Generation inputGeneration(T state) {
        return Generation.constant();
    }

    /**
     * Returns the live {@link WorkingValue} for this container load, rebuilding whenever
     * {@code state} changes across container reloads.
     */
    protected WorkingValue getWorkingValue(T state) {
        WorkingValue current = workingValue;
        if (current == null || current.state != state) {
            current = createWorkingValue(state);
            workingValue = current;
        }

        return current;
    }

    /**
     * Factory method for subclasses that need custom step/clamp logic for scroll.
     * The default implementation returns a plain {@link WorkingValue} backed by
     * {@link #resolveInput}.
     */
    protected WorkingValue createWorkingValue(T state) {
        return new WorkingValue(state);
    }

    /**
     * The working value as the button's stack-size overlay, or blank while it cannot be resolved —
     * a button showing nothing reads better than one showing a placeholder that isn't a real amount.
     */
    protected String formatWorkingValue(T state) {
        return getWorkingValue(state).get().map(ResolvedInput::format).orElse("");
    }

    public interface SignInputState {
        ItemInfo inputSign();
    }

    public sealed interface ResolvedInput permits ResolvedInput.Value, ResolvedInput.ItemSearch {
        String format();

        record Value(Number amount) implements ResolvedInput {
            @Override
            public String format() {
                double d = amount.doubleValue();
                if (!Double.isFinite(d)) return "0";

                BigDecimal rounded = BigDecimal.valueOf(d).setScale(1, RoundingMode.HALF_UP);
                if (rounded.remainder(BigDecimal.ONE).signum() == 0) {
                    return rounded.setScale(0, RoundingMode.UNNECESSARY).toPlainString();
                }

                return rounded.toPlainString();
            }
        }

        record ItemSearch(String searchTerm) implements ResolvedInput {
            @Override
            public String format() {
                return searchTerm;
            }
        }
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
        private static final Object UNSET = new Object();

        private final T state;
        private final Generation generation;
        private @Nullable Object stamp = UNSET;
        private Optional<ResolvedInput> cached = Optional.empty();

        WorkingValue(T state) {
            this.state = state;
            this.generation = inputGeneration(state);
        }

        public Optional<ResolvedInput> get() {
            if (stamp != UNSET && generation.isCurrent(stamp)) {
                return cached;
            }

            Object nextStamp = generation.capture();
            Optional<ResolvedInput> value = resolveInput(state);
            if (value.isPresent()) {
                this.stamp = nextStamp;
                this.cached = value;
            } else {
                this.stamp = UNSET;
                this.cached = Optional.empty();
            }

            return value;
        }
    }

    public abstract static class TransactionAmount extends SignInputHelper<TransactionAmount.TransactionState> {
        protected TransactionAmount(String name, SignTriggerLayout layout) {
            super(name, layout);
        }

        @Override
        protected Optional<TransactionState> makeState(ContainerLoadedEvent event) {
            ScreenContext context = event.asContext();

            Optional<ItemInfo> inputSign = layout.resolveSignTrigger(context);
            if (inputSign.isEmpty()) return Optional.empty();

            Optional<ScreenContext> productPage = ScreenManager.getInstance().findBack(BazaarScreenType.PRODUCT_PAGE);
            if (productPage.isEmpty()) return Optional.empty();

            Optional<ItemInfo> productItem = ProductLayouts.Page.INSTANCE.resolve(productPage.get(), ProductLayouts.Page.ITEM_DISPLAY);
            if (productItem.isEmpty()) return Optional.empty();

            Optional<ProductInfo> productInfo = ProductLayouts.Page.displayProduct(productPage.get());
            if (productInfo.isEmpty()) return Optional.empty();

            double purse = CurrencyAPI.INSTANCE.getPurse();

            Minecraft client = Minecraft.getInstance();
            LocalPlayer player = client.player;
            if (player == null) return Optional.empty();

            return Optional.of(new TransactionState(
                    purse, productInfo.get(), productItem.get(), inputSign.get(), player.getInventory(), context));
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

        /** The prospect with which to resolve the output value. */
        protected abstract AmountStrategy getAmountStrategy();

        protected abstract int computeFixedValue(TransactionState state);

        protected abstract OptionalInt computeMaxValue(TransactionState state);

        public enum AmountStrategy implements TranslatableEnum {
            FIXED,
            MAX;

            @Override
            public String translationPrefix() {
                return "bazaarutils.bazaar.amount_strategy";
            }
        }

        public record TransactionState(
                Double purse,
                ProductInfo productInfo,
                ItemInfo productItem,
                ItemInfo inputSign,
                Inventory playerInventory,
                ScreenContext context
        ) implements SignInputState {}

        public static final class WhenFixedStrategy extends MethodEquals<TransactionAmount, AmountStrategy> {
            public WhenFixedStrategy() {
                super(TransactionAmount.class, TransactionAmount::getAmountStrategy, AmountStrategy.FIXED);
            }
        }
    }

    public abstract static class TransactionCost extends SignInputHelper<TransactionCost.TransactionState> {
        protected TransactionCost(String name, SignTriggerLayout layout) {
            super(name, layout);
        }

        @Override
        protected Optional<TransactionState> makeState(ContainerLoadedEvent event) {
            ScreenContext context = event.asContext();

            ProfileKey key = ProfileKey.current().orElse(null);
            if (key == null) {
                LOG.warn("{} skipped — profile data not loaded yet", this.name);
                return Optional.empty();
            }

            Optional<ItemInfo> inputSign = layout.resolveSignTrigger(context);
            if (inputSign.isEmpty()) return Optional.empty();

            Optional<ProductInfo> productInfo = getItemProductInfo();
            if (productInfo.isEmpty()) return Optional.empty();

            return Optional.of(new TransactionState(key, productInfo.get(), inputSign.get(), context));
        }

        @Override
        protected String getButtonItemStackSize(TransactionState state) {
            return formatWorkingValue(state);
        }

        @Override
        protected Generation inputGeneration(TransactionState state) {
            return BazaarDataQuery.generation(state.productInfo().getProductId())
                    .and(UserOrdersStorage.generation())
                    .and(ApiSnapshotDataSource::hasAppliedSnapshot);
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
                if (!ApiSnapshotDataSource.hasAppliedSnapshot()) {
                    return Optional.empty();
                }

                double market = Math.max(PriceInfo.MINIMUM_PRICE, getEmptyMarketPrice());
                double fallback = getPricingPosition().adjust(market, getTransactionType());
                LOG.debug("{}.resolveInput: book empty for {} {} @ {} — using fallback price {}",
                        name, state.productInfo().getProductId(), getTransactionType(), getPricingPosition(), fallback);

                return Optional.of(new ResolvedInput.Value(fallback));
            }

            return Optional.of(new ResolvedInput.Value(price.getAsDouble()));
        }

        /** The prospect with which to resolve the output value. */
        protected abstract PricingPosition getPricingPosition();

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

        protected Optional<ProductInfo> getItemProductInfo() {
            return ScreenManager.getInstance()
                    .findBack(BazaarScreenType.PRODUCT_PAGE)
                    .flatMap(ProductLayouts.Page::displayProduct);
        }

        public record TransactionState(
                ProfileKey key,
                ProductInfo productInfo,
                ItemInfo inputSign,
                ScreenContext context
        ) implements SignInputState {}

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
    }

    public abstract static class TransactionFlip extends TransactionCost {
        protected TransactionFlip(String name, SignTriggerLayout layout) {
            super(name, layout);
        }

        @Override
        protected Generation inputGeneration(TransactionState state) {
            return super.inputGeneration(state).and(HandledOrderAPI.generation());
        }

        @Override
        protected Optional<ProductInfo> getItemProductInfo() {
            var result = HandledOrderAPI.getAsInfo()
                    .map(ProductInfo.class::cast);

            if (result.isEmpty()) LOG.warn("Flip helper found no current order selected in data layer — price will be unavailable");

            return result;
        }
    }
}
