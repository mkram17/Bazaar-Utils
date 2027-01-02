package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.location.LocationAPI;

import java.util.Arrays;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Composable, self-describing delivery predicate evaluated over a {@link NotificationSubject}
 * and an optional {@link BusPayload} (null during pre-render admission checks).
 * Forms a boolean lattice ({@link #always()} = ⊤, {@link #never()} = ⊥) with algebraic simplification
 * on {@link #and}, {@link #or}, and {@link #negate()}.
 */
@NullMarked
public sealed interface NotificationCondition<P extends BusPayload> extends Describable
        permits NotificationCondition.Leaf, NotificationCondition.And, NotificationCondition.Or, NotificationCondition.Not {

    NotificationCondition<?> TOP = new Leaf<>("Always", (subject, payload) -> true);
    NotificationCondition<?> BOTTOM = new Leaf<>("Never", (subject, payload) -> false);

    NotificationCondition<BusPayload.Sound> SOUND_PLAYABLE = of(
            "SoundPlayable",
            (subject, payload) -> payload != null && payload.isDeliverable()
    );

    NotificationCondition<BusPayload.Command> COMMAND_NON_EMPTY = of(
            "CommandNonEmpty",
            (subject, payload) -> payload != null && payload.isDeliverable()
    );

    boolean test(NotificationSubject subject, @Nullable P payload);

    /** Evaluates this condition at admission time before bus payloads have been rendered. */
    default boolean testSubject(NotificationSubject subject) {
        return test(subject, null);
    }

    /** Contravariant zero-allocation narrowing (e.g. {@code NotificationCondition<BusPayload>} to a concrete payload). */
    @SuppressWarnings("unchecked")
    default <Q extends P> NotificationCondition<Q> narrow() {
        return (NotificationCondition<Q>) this;
    }

    default NotificationCondition<P> and(NotificationCondition<P> other) {
        if (this == TOP) return other;
        if (other == TOP) return this;
        if (this == BOTTOM || other == BOTTOM) return never();
        if (this == other) return this;
        if ((this instanceof Not<P>(NotificationCondition<P> inner) && inner == other)
                || (other instanceof Not<P>(NotificationCondition<P> inner2) && inner2 == this)) {
            return never();
        }
        return new And<>(this, other);
    }

    default NotificationCondition<P> or(NotificationCondition<P> other) {
        if (this == BOTTOM) return other;
        if (other == BOTTOM) return this;
        if (this == TOP || other == TOP) return always();
        if (this == other) return this;
        if ((this instanceof Not<P>(NotificationCondition<P> inner) && inner == other)
                || (other instanceof Not<P>(NotificationCondition<P> inner2) && inner2 == this)) {
            return always();
        }
        return new Or<>(this, other);
    }

    default NotificationCondition<P> negate() {
        if (this == TOP) return never();
        if (this == BOTTOM) return always();
        if (this instanceof Not<P>(NotificationCondition<P> inner)) {
            return inner;
        }
        return new Not<>(this);
    }

    @SuppressWarnings("unchecked")
    static <P extends BusPayload> NotificationCondition<P> always() {
        return (NotificationCondition<P>) TOP;
    }

    @SuppressWarnings("unchecked")
    static <P extends BusPayload> NotificationCondition<P> never() {
        return (NotificationCondition<P>) BOTTOM;
    }

    static <P extends BusPayload> NotificationCondition<P> all(
            List<NotificationCondition<P>> conditions
    ) {
        NotificationCondition<P> combined = always();
        for (NotificationCondition<P> condition : conditions) {
            combined = combined.and(condition);
        }
        return combined;
    }

    static <P extends BusPayload> NotificationCondition<P> any(
            List<NotificationCondition<P>> conditions
    ) {
        NotificationCondition<P> combined = never();
        for (NotificationCondition<P> condition : conditions) {
            combined = combined.or(condition);
        }
        return combined;
    }

    static <P extends BusPayload> NotificationCondition<P> of(
            String description,
            BiPredicate<NotificationSubject, @Nullable P> predicate
    ) {
        return new Leaf<>(description, predicate);
    }

    static <P extends BusPayload> NotificationCondition<P> of(
            String description,
            Predicate<NotificationSubject> predicate
    ) {
        return new Leaf<>(description, (subject, payload) -> predicate.test(subject));
    }

    static <P extends BusPayload> NotificationCondition<P> of(
            String description,
            BooleanSupplier predicate
    ) {
        return new Leaf<>(description, (subject, payload) -> predicate.getAsBoolean());
    }

    static <P extends BusPayload> NotificationCondition<P> windowUnfocused() {
        return of("WindowUnfocused", () -> {
            Minecraft client = Minecraft.getInstance();
            return client != null && !client.isWindowActive();
        });
    }

    static <P extends BusPayload> NotificationCondition<P> guiReady() {
        return of("GuiReady", () -> {
            Minecraft client = Minecraft.getInstance();
            return client != null && client.gui != null;
        });
    }

    static <P extends BusPayload> NotificationCondition<P> playerPresent() {
        return of("PlayerPresent", () -> {
            Minecraft client = Minecraft.getInstance();
            return client != null && client.player != null && client.level != null;
        });
    }

    static <P extends BusPayload> NotificationCondition<P> onSkyBlock() {
        return of("OnSkyBlock", () -> LocationAPI.INSTANCE.isOnSkyBlock());
    }

    static <P extends BusPayload> NotificationCondition<P> currentProfileOnly() {
        return of("CurrentProfileOnly", NotificationSubject::isCurrentProfile);
    }

    static <P extends BusPayload> NotificationCondition<P> notOnScreen(ScreenType... blocked) {
        ScreenType[] copy = blocked.clone();
        String label = "NotOnScreen(" + Arrays.stream(copy)
                .map(ScreenType::name)
                .collect(Collectors.joining(",")) + ")";
        return of(label, () -> ScreenManager.getInstance().current()
                .flatMap(ScreenContext::type)
                .map(active -> {
                    for (ScreenType b : copy) {
                        if (b.includes(active)) return false;
                    }
                    return true;
                })
                .orElse(true));
    }

    record Leaf<P extends BusPayload>(
            String description,
            BiPredicate<NotificationSubject, @Nullable P> predicate
    ) implements NotificationCondition<P> {
        @Override
        public boolean test(NotificationSubject subject, @Nullable P payload) {
            return predicate.test(subject, payload);
        }

        @Override
        public String describe() {
            return description;
        }
    }

    record And<P extends BusPayload>(
            NotificationCondition<P> left,
            NotificationCondition<P> right
    ) implements NotificationCondition<P> {
        @Override
        public boolean test(NotificationSubject subject, @Nullable P payload) {
            return left.test(subject, payload) && right.test(subject, payload);
        }

        @Override
        public String describe() {
            return "(" + left.describe() + " && " + right.describe() + ")";
        }
    }

    record Or<P extends BusPayload>(
            NotificationCondition<P> left,
            NotificationCondition<P> right
    ) implements NotificationCondition<P> {
        @Override
        public boolean test(NotificationSubject subject, @Nullable P payload) {
            return left.test(subject, payload) || right.test(subject, payload);
        }

        @Override
        public String describe() {
            return "(" + left.describe() + " || " + right.describe() + ")";
        }
    }

    record Not<P extends BusPayload>(
            NotificationCondition<P> inner
    ) implements NotificationCondition<P> {
        @Override
        public boolean test(NotificationSubject subject, @Nullable P payload) {
            return !inner.test(subject, payload);
        }

        @Override
        public String describe() {
            return "!" + inner.describe();
        }
    }
}
