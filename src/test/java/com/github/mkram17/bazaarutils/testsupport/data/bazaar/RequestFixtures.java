package com.github.mkram17.bazaarutils.testsupport.data.bazaar;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.OptionalInt;
import java.util.UUID;

/** Fluent builders and compact shortcuts for {@link ProfileKey} and {@link OrderRequest} instances. */
public final class RequestFixtures {
    private RequestFixtures() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull ProfileKey profile(@NotNull String name) {
        return new ProfileKey(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)), name);
    }

    public static @NotNull PlaceBuilder place(@NotNull String productId) {
        return new PlaceBuilder(productId);
    }

    public static @NotNull ConfirmationPlaceBuilder place(
            @NotNull TransactionConfirmationParser.ParsedConfirmation.Submitted confirmation
    ) {
        return new ConfirmationPlaceBuilder(confirmation);
    }

    public static @NotNull ClaimBuilder claim(@NotNull Order target) {
        return new ClaimBuilder(target);
    }

    public static @NotNull CancelBuilder cancel(@NotNull Order target) {
        return new CancelBuilder(target);
    }

    public static @NotNull FlipBuilder flip(@NotNull Order targetBuy) {
        return new FlipBuilder(targetBuy);
    }

    public static @NotNull OrderRequest.Place placeReq(
            @NotNull UUID id,
            long ts,
            @NotNull TransactionConfirmationParser.ParsedConfirmation.Submitted confirmation
    ) {
        return place(confirmation).id(id).at(ts).build();
    }

    public static @NotNull OrderRequest.Place placeReq(
            @NotNull TransactionConfirmationParser.ParsedConfirmation.Submitted confirmation,
            long ts
    ) {
        return place(confirmation).at(ts).build();
    }

    public static @NotNull OrderRequest.Claim claimReq(
            @NotNull Order target,
            @NotNull OptionalInt projectedClaim,
            long ts
    ) {
        return claim(target).projected(projectedClaim).at(ts).build();
    }

    public static @NotNull OrderRequest.Cancel cancelReq(@NotNull Order target, long ts) {
        return cancel(target).at(ts).build();
    }

    public static @NotNull OrderRequest.Cancel cancelReq(
            @NotNull Order target,
            @Nullable OrderRequest.CancelHint hint,
            long ts
    ) {
        return cancel(target).hint(hint).at(ts).build();
    }

    public static @NotNull OrderRequest.Flip flipReq(@NotNull Order targetBuy, double sellPrice, long ts) {
        return flip(targetBuy).sellPrice(sellPrice).at(ts).build();
    }

    public static @NotNull OrderRequest.Flip flipReq(
            @NotNull Order targetBuy,
            @NotNull TransactionConfirmationParser.ParsedFlipPrice.Submitted priceInput,
            long ts
    ) {
        return flip(targetBuy).priceInput(priceInput).at(ts).build();
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public static final class PlaceBuilder {
        private final @NotNull String productId;

        private @NotNull UUID id = UUID.randomUUID();
        private @NotNull String displayName;
        private @NotNull TransactionType.Side side = TransactionType.Side.BUY;
        private double price = 10.0;
        private int volume = 100;
        private long timestamp;

        private PlaceBuilder(@NotNull String productId) {
            this.productId = productId;
            this.displayName = productId;
        }

        public @NotNull PlaceBuilder id(@NotNull UUID id) {
            this.id = id;
            return this;
        }

        public @NotNull PlaceBuilder name(@NotNull String displayName) {
            this.displayName = displayName;
            return this;
        }

        public @NotNull PlaceBuilder side(@NotNull TransactionType.Side side) {
            this.side = side;
            return this;
        }

        public @NotNull PlaceBuilder buy() {
            return side(TransactionType.Side.BUY);
        }

        public @NotNull PlaceBuilder sell() {
            return side(TransactionType.Side.SELL);
        }

        public @NotNull PlaceBuilder price(double price) {
            this.price = price;
            return this;
        }

        public @NotNull PlaceBuilder volume(int volume) {
            this.volume = volume;
            return this;
        }

        public @NotNull PlaceBuilder at(long timestamp) {
            this.timestamp = timestamp;
            return this;
        }

        public @NotNull OrderRequest.Place build() {
            return new OrderRequest.Place(
                    id,
                    timestamp,
                    OrderInfo.of(displayName, productId, side, price, volume, true));
        }
    }

    public static final class ConfirmationPlaceBuilder {
        private final @NotNull TransactionConfirmationParser.ParsedConfirmation.Submitted confirmation;

        private @NotNull UUID id = UUID.randomUUID();
        private long timestamp;

        private ConfirmationPlaceBuilder(
                @NotNull TransactionConfirmationParser.ParsedConfirmation.Submitted confirmation
        ) {
            this.confirmation = confirmation;
        }

        public @NotNull ConfirmationPlaceBuilder id(@NotNull UUID id) {
            this.id = id;
            return this;
        }

        public @NotNull ConfirmationPlaceBuilder at(long timestamp) {
            this.timestamp = timestamp;
            return this;
        }

        public @NotNull OrderRequest.Place build() {
            return new OrderRequest.Place(id, timestamp, confirmation);
        }
    }

    public static final class ClaimBuilder {
        private final @NotNull Order target;

        private @NotNull UUID id = UUID.randomUUID();
        private @NotNull OptionalInt projectedClaim = OptionalInt.empty();
        private @NotNull OrderRequest.ClaimDestination destination = OrderRequest.ClaimDestination.INVENTORY;
        private @Nullable OrderRequest.ClaimHint hint;
        private long timestamp;

        private ClaimBuilder(@NotNull Order target) {
            this.target = target;
        }

        public @NotNull ClaimBuilder id(@NotNull UUID id) {
            this.id = id;
            return this;
        }

        public @NotNull ClaimBuilder projected(int projectedClaim) {
            this.projectedClaim = OptionalInt.of(projectedClaim);
            return this;
        }

        public @NotNull ClaimBuilder projected(@NotNull OptionalInt projectedClaim) {
            this.projectedClaim = projectedClaim;
            return this;
        }

        public @NotNull ClaimBuilder destination(@NotNull OrderRequest.ClaimDestination destination) {
            this.destination = destination;
            return this;
        }

        public @NotNull ClaimBuilder hint(@Nullable OrderRequest.ClaimHint hint) {
            this.hint = hint;
            return this;
        }

        public @NotNull ClaimBuilder at(long timestamp) {
            this.timestamp = timestamp;
            return this;
        }

        public @NotNull OrderRequest.Claim build() {
            return new OrderRequest.Claim(id, timestamp, target, projectedClaim, destination, hint);
        }
    }

    public static final class CancelBuilder {
        private final @NotNull Order target;

        private @NotNull UUID id = UUID.randomUUID();
        private @Nullable OrderRequest.CancelHint hint;
        private long timestamp;

        private CancelBuilder(@NotNull Order target) {
            this.target = target;
        }

        public @NotNull CancelBuilder id(@NotNull UUID id) {
            this.id = id;
            return this;
        }

        public @NotNull CancelBuilder hint(@Nullable OrderRequest.CancelHint hint) {
            this.hint = hint;
            return this;
        }

        public @NotNull CancelBuilder at(long timestamp) {
            this.timestamp = timestamp;
            return this;
        }

        public @NotNull OrderRequest.Cancel build() {
            return new OrderRequest.Cancel(id, timestamp, target, hint);
        }
    }

    public static final class FlipBuilder {
        private final @NotNull Order targetBuy;

        private @NotNull UUID id = UUID.randomUUID();
        private @Nullable Double sellPrice;
        private @Nullable TransactionConfirmationParser.ParsedFlipPrice.Submitted priceInput;
        private long timestamp;

        private FlipBuilder(@NotNull Order targetBuy) {
            this.targetBuy = targetBuy;
        }

        public @NotNull FlipBuilder id(@NotNull UUID id) {
            this.id = id;
            return this;
        }

        public @NotNull FlipBuilder sellPrice(double sellPrice) {
            this.sellPrice = sellPrice;
            this.priceInput = null;
            return this;
        }

        public @NotNull FlipBuilder price(double sellPrice) {
            return sellPrice(sellPrice);
        }

        public @NotNull FlipBuilder priceInput(
                @NotNull TransactionConfirmationParser.ParsedFlipPrice.Submitted priceInput
        ) {
            this.priceInput = priceInput;
            this.sellPrice = null;
            return this;
        }

        public @NotNull FlipBuilder price(
                @NotNull TransactionConfirmationParser.ParsedFlipPrice.Submitted priceInput
        ) {
            return priceInput(priceInput);
        }

        public @NotNull FlipBuilder at(long timestamp) {
            this.timestamp = timestamp;
            return this;
        }

        public @NotNull OrderRequest.Flip build() {
            if (priceInput != null) {
                return new OrderRequest.Flip(id, timestamp, targetBuy, priceInput);
            }
            double resolvedPrice = sellPrice != null ? sellPrice : 0.0;
            return new OrderRequest.Flip(id, timestamp, targetBuy, resolvedPrice);
        }
    }
}
