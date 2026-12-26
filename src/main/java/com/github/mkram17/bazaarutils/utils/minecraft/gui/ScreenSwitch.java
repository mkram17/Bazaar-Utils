package com.github.mkram17.bazaarutils.utils.minecraft.gui;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Fluent screen-type dispatch modeled after {@link Optional}.
 *
 * State is encoded in a single {@code payload} field — exactly as Optional
 * encodes presence in its {@code value} field:
 * <ul>
 *   <li>{@code null}  — unmatched (no branch has fired)
 *   <li>{@code VOID}  — matched by a side-effecting branch (no return value)
 *   <li>{@code R}     — matched by a value-returning branch
 * </ul>
 *
 * Each {@code when()} either returns {@code this} (guard didn't match, or
 * already matched) or a new matched instance.
 */
@SuppressWarnings("unchecked")
public final class ScreenSwitch<R> {
    /** Sentinel: a branch fired but produced no value (side-effecting). */
    private static final Object VOID = new Object();

    /** Sentinel: no context available — all branches skip. */
    private static final ScreenSwitch<?> NO_CONTEXT = new ScreenSwitch<>(null, null);

    private final @Nullable ScreenContext context;

    /**
     * {@code null} → unmatched
     * {@code VOID} → matched, no value
     * anything else → matched, cast to R
     */
    private final @Nullable Object payload;

    private ScreenSwitch(@Nullable ScreenContext context, @Nullable Object payload) {
        this.context = context;
        this.payload = payload;
    }

    public static <R> @NotNull ScreenSwitch<R> on(@Nullable ScreenContext context) {
        return context == null
                ? (ScreenSwitch<R>) NO_CONTEXT
                : new ScreenSwitch<>(context, null);
    }

    public static <R> @NotNull ScreenSwitch<R> on(@NotNull ContainerLoadedEvent event) {
        return on(event.asContext());
    }

    public static <R> @NotNull ScreenSwitch<R> onCurrent() {
        return on(ScreenManager.getInstance().currentOrNull());
    }

    public boolean isMatched() {
        return payload != null;
    }

    private boolean hasValue() {
        return payload != null && payload != VOID;
    }

    public @NotNull ScreenSwitch<R> when(@NotNull ScreenType type, @NotNull Function<ScreenContext, ? extends R> mapper) {
        if (payload != null || context == null || !context.is(type)) return this;

        return new ScreenSwitch<>(context, mapper.apply(context));
    }

    public <T extends Enum<T> & ScreenType> @NotNull ScreenSwitch<R> when(@NotNull ScreenMatcher<T> matcher, @NotNull Function<ScreenContext, ? extends R> mapper) {
        if (payload != null || !matcher.matches(context)) return this;

        return new ScreenSwitch<>(context, mapper.apply(context));
    }

    public @NotNull ScreenSwitch<R> then(@NotNull ScreenType type, @NotNull Consumer<ScreenContext> action) {
        if (payload != null || context == null || !context.is(type)) return this;

        action.accept(context);

        return new ScreenSwitch<>(context, VOID);
    }

    public <T extends Enum<T> & ScreenType> @NotNull ScreenSwitch<R> then(@NotNull ScreenMatcher<T> matcher, @NotNull Consumer<ScreenContext> action) {
        if (payload != null || !matcher.matches(context)) return this;

        action.accept(context);

        return new ScreenSwitch<>(context, VOID);
    }

    public @NotNull Optional<R> toOptional() {
        return hasValue() ? Optional.of((R) payload) : Optional.empty();
    }

    public @NotNull R orElse(@Nullable R fallback) {
        return hasValue() ? (R) payload : fallback;
    }

    public @NotNull R orElseGet(@NotNull Supplier<? extends R> supplier) {
        return hasValue() ? (R) payload : supplier.get();
    }

    public void orElse(@NotNull Runnable action) {
        if (payload == null) action.run();
    }

    public void orElse(@NotNull Consumer<@Nullable ScreenContext> action) {
        if (payload == null) action.accept(context);
    }

    public @NotNull R orElseThrow() {
        if (!hasValue()) throw new NoSuchElementException("No matching screen type");

        return (R) payload;
    }

    public <X extends Throwable> @NotNull R orElseThrow(@NotNull Supplier<? extends X> supplier) throws X {
        if (!hasValue()) throw supplier.get();

        return (R) payload;
    }

    public @NotNull ScreenSwitch<R> ifMatched(@NotNull Consumer<? super R> action) {
        if (hasValue()) action.accept((R) payload);

        return this;
    }

    public <U> @NotNull Optional<U> map(@NotNull Function<? super R, ? extends U> mapper) {
        return toOptional().map(mapper);
    }

    public <U> @NotNull Optional<U> flatMap(@NotNull Function<? super R, Optional<? extends U>> mapper) {
        return toOptional().flatMap(mapper);
    }

    @Override
    public @NotNull String toString() {
        if (payload == null)  return "ScreenSwitch.unmatched";
        if (payload == VOID)  return "ScreenSwitch.matched[void]";

        return "ScreenSwitch.matched[" + payload + "]";
    }
}