package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateDispatchCodec;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Who placed a tracked order, and — a separate question — whether the order's
 * profile is shared with anyone else who could still act on it since.
 */
@GenerateDispatchCodec
public sealed interface OrderAttribution extends Describable permits
        OrderAttribution.Self,
        OrderAttribution.SelfInCoop,
        OrderAttribution.CoopPeer {

    /** Placed by the local player, on a profile not known to be coop. No one else can act on it. */
    @GenerateCodec
    record Self() implements OrderAttribution {
        public static final Self INSTANCE = new Self();
    }

    /**
     * Placed by the local player, on a profile known to be coop. Distinct from
     * {@link Self} because {@link #isCoopContext()} must still return {@code true}
     * for it — the order stays exposed to a peer's claim or cancel despite being
     * self-placed.
     */
    @GenerateCodec
    record SelfInCoop() implements OrderAttribution {
        public static final SelfInCoop INSTANCE = new SelfInCoop();
    }

    /**
     * Placed by a co-op peer other than the local player. {@code username} is present when
     * observed from an Orders screen "By:" line, and empty when synthesized from a
     * {@code "Your co-op ..."} fill chat message prior to screen reconciliation.
     */
    @GenerateCodec
    record CoopPeer(@NotNull Optional<String> username) implements OrderAttribution {
        public static final CoopPeer UNKNOWN = new CoopPeer(Optional.empty());

        public CoopPeer {
            username.ifPresent(name -> {
                if (name.isBlank()) {
                    throw new IllegalArgumentException("CoopPeer username must not be blank");
                }
            });
        }

        public static @NotNull CoopPeer of(@NotNull String username) {
            return new CoopPeer(Optional.of(username));
        }
    }

    static @NotNull OrderAttribution self(boolean isKnownCoop) {
        return isKnownCoop ? SelfInCoop.INSTANCE : Self.INSTANCE;
    }

    /**
     * {@code true} when this order is known to belong to a co-op profile — {@link SelfInCoop}
     * or {@link CoopPeer}.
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
     * underlying order. {@link CoopPeer#UNKNOWN} is compatible with any {@link CoopPeer},
     * while named {@link CoopPeer} instances must match case-insensitively.
     */
    default boolean compatibleWith(@NotNull OrderAttribution observed) {
        return switch (this) {
            case Self _, SelfInCoop _ -> observed instanceof Self || observed instanceof SelfInCoop;
            case CoopPeer(Optional<String> username) -> observed instanceof CoopPeer(Optional<String> other)
                    && (username.isEmpty() || other.isEmpty() || username.get().equalsIgnoreCase(other.get()));
        };
    }

    /**
     * Returns the more specific attribution when reconciling {@code this} against {@code observed},
     * upgrading {@link Self} → {@link SelfInCoop} and {@link CoopPeer#UNKNOWN} → named {@link CoopPeer}
     * without ever downgrading a more specific attribution.
     */
    default @NotNull OrderAttribution reconciledWith(@NotNull OrderAttribution observed) {
        return switch (this) {
            case Self _ -> observed instanceof SelfInCoop ? observed : this;
            case SelfInCoop _ -> this;
            case CoopPeer(Optional<String> username) ->
                    (username.isEmpty() && observed instanceof CoopPeer(Optional<String> other) && other.isPresent())
                            ? observed
                            : this;
        };
    }

    default @NotNull String token() {
        return switch (this) {
            case Self _ -> "self";
            case SelfInCoop _ -> "coop[self]";
            case CoopPeer(Optional<String> username) -> username
                    .map(name -> "coop[peer=" + name + "]")
                    .orElse("coop[peer]");
        };
    }

    @Override
    default @NotNull String describe() {
        return "attrib=" + token();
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
                    : CoopPeer.of(byUsername);
        }

        return self(isKnownCoop);
    }
}
