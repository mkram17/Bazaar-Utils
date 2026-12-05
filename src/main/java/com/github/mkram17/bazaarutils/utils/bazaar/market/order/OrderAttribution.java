package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.utils.Describable;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Who placed a tracked order, and — a separate question — whether the order's
 * profile is shared with anyone else who could still act on it since.
 */
public sealed interface OrderAttribution extends Describable permits
        OrderAttribution.Self,
        OrderAttribution.SelfInCoop,
        OrderAttribution.CoopPeer,
        OrderAttribution.Unknown {

    Codec<OrderAttribution> CODEC = Codec.STRING.partialDispatch(
            "type",
            attribution -> DataResult.success(switch (attribution) {
                case Self ignored -> "self";
                case SelfInCoop ignored -> "self_in_coop";
                case CoopPeer ignored -> "coop_peer";
                case Unknown ignored -> "unknown";
            }),
            type -> switch (type) {
                case "self" -> DataResult.success(Self.CODEC);
                case "self_in_coop" -> DataResult.success(SelfInCoop.CODEC);
                case "coop_peer" -> DataResult.success(CoopPeer.CODEC);
                case "unknown" -> DataResult.success(Unknown.CODEC);
                default -> DataResult.error(() -> "Unknown OrderAttribution: " + type);
            }
    );

    /** Placed by the local player, on a profile not known to be coop. No one else can act on it. */
    record Self() implements OrderAttribution {
        public static final Self INSTANCE = new Self();
        static final MapCodec<Self> CODEC = MapCodec.unit(INSTANCE);
    }

    /**
     * Placed by the local player, on a profile known to be coop. Distinct from
     * {@link Self} because {@link #isCoopContext()} must still return {@code true}
     * for it — the order stays exposed to a peer's claim or cancel despite being
     * self-placed.
     */
    record SelfInCoop() implements OrderAttribution {
        public static final SelfInCoop INSTANCE = new SelfInCoop();
        static final MapCodec<SelfInCoop> CODEC = MapCodec.unit(INSTANCE);
    }

    /** Placed by {@code username}, a confirmed coop peer other than the local player. */
    record CoopPeer(@NotNull String username) implements OrderAttribution {
        static final MapCodec<CoopPeer> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(Codec.STRING.fieldOf("username").forGetter(CoopPeer::username))
                        .apply(instance, CoopPeer::new));

        public CoopPeer {
            Objects.requireNonNull(username, "username");
            if (username.isBlank()) {
                throw new IllegalArgumentException("CoopPeer username must not be blank");
            }
        }
    }

    /**
     * Unconfirmed attribution — synthesized from a fill notification for an order placed
     * elsewhere (either a co-op peer or the local player on another client).
     */
    record Unknown() implements OrderAttribution {
        public static final Unknown INSTANCE = new Unknown();

        static final MapCodec<Unknown> CODEC = MapCodec.unit(INSTANCE);
    }

    /**
     * {@code true} when this order is known to belong to a co-op profile — {@link SelfInCoop}
     * or {@link CoopPeer}. Does not hold for {@link Self} or {@link Unknown}, since
     * {@link Unknown} can originate on a solo profile from another client.
     */
    default boolean isCoopContext() {
        return this instanceof SelfInCoop || this instanceof CoopPeer;
    }

    /** {@code true} only for a confirmed peer order — {@link CoopPeer} specifically. Narrower than {@link #isCoopContext()}. */
    default boolean isConfirmedPeer() {
        return this instanceof CoopPeer;
    }

    /**
     * Returns {@code true} when {@code this} and {@code observed} could describe the same
     * underlying order. {@link Unknown} is symmetrically compatible with every attribution,
     * since an unreconciled order may belong to the local player or any co-op peer.
     */
    default boolean compatibleWith(@NotNull OrderAttribution observed) {
        if (this instanceof Unknown || observed instanceof Unknown) return true;

        return switch (this) {
            case Self _, SelfInCoop _ -> observed instanceof Self || observed instanceof SelfInCoop;
            case CoopPeer(String username) -> observed instanceof CoopPeer(String other) && username.equalsIgnoreCase(other);
            case Unknown _ -> true;
        };
    }

    /**
     * Returns the more specific attribution when reconciling {@code this} against {@code observed},
     * upgrading {@link Self} → {@link SelfInCoop} and {@link Unknown} → any observed attribution
     * without ever downgrading a more specific attribution.
     */
    default @NotNull OrderAttribution reconciledWith(@NotNull OrderAttribution observed) {
        return switch (this) {
            case Self ignored -> observed instanceof SelfInCoop ? observed : this;
            case Unknown ignored -> observed;
            case SelfInCoop ignored -> this;
            case CoopPeer ignored -> this;
        };
    }

    @Override
    default @NotNull String describe() {
        return switch (this) {
            case Self ignored -> "attrib=self";
            case SelfInCoop ignored -> "attrib=coop[self]";
            case CoopPeer(String username) -> "attrib=coop[peer=" + username + "]";
            case Unknown ignored -> "attrib=unknown";
        };
    }

    /**
     * Resolves attribution from a parsed "By:" lore line. Because Hypixel only renders
     * "By:" on co-op profiles, any non-blank {@code byUsername} implies a co-op context —
     * returning {@link SelfInCoop} when it matches {@code localPlayerName} and
     * {@link CoopPeer} otherwise. When {@code byUsername} is absent or blank, falls back
     * to {@code isKnownCoop}.
     */
    static @NotNull OrderAttribution fromByLine(@Nullable String byUsername, @NotNull String localPlayerName, boolean isKnownCoop) {
        if (byUsername != null && !byUsername.isBlank()) {
            return byUsername.equalsIgnoreCase(localPlayerName)
                    ? SelfInCoop.INSTANCE
                    : new CoopPeer(byUsername);
        }

        return isKnownCoop ? SelfInCoop.INSTANCE : Self.INSTANCE;
    }
}
