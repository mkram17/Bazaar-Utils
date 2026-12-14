package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.utils.minecraft.item.groups.StateItemGroup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

public sealed interface ItemRef {
    record Direct(@NotNull ItemStackTemplate template) implements ItemRef {}
    record ById(@NotNull Supplier<@Nullable String> id) implements ItemRef {}
    record Stateful<S>(
            @NotNull Optional<ItemRef> source,
            @NotNull Supplier<S> state,
            @NotNull List<StateItemGroup<S>> groups
    ) implements ItemRef {
        static <S> @NotNull Stateful<S> of(@NotNull Supplier<S> state, @NotNull List<StateItemGroup<S>> groups) {
            return new Stateful<>(Optional.empty(), state, groups);
        }
    }

    /**
     * Resolves this reference to an immutable {@link ItemStackTemplate}, or {@link Optional#empty()}
     * when a {@link ById} lookup misses {@link ItemsRepo} or a {@link Stateful} reference has no source
     * and no matching group.
     */
    default @NotNull Optional<ItemStackTemplate> resolveTemplate() {
        return resolveTemplate(null);
    }

    default @NotNull Optional<ItemStackTemplate> resolveTemplate(@Nullable ItemStackTemplate fallback) {
        return switch (this) {
            case Direct(ItemStackTemplate template) -> Optional.of(template);
            case ById(var id) -> Optional.ofNullable(resolveId(id.get(), fallback));
            case Stateful<?> stateful -> Optional.ofNullable(resolveStatefulTemplate(stateful, fallback));
        };
    }

    default @NotNull Optional<ItemStack> resolveStack() {
        return resolveTemplate().map(ItemStackTemplate::create);
    }

    private static @Nullable ItemStackTemplate resolveId(@Nullable String rawId, @Nullable ItemStackTemplate fallback) {
        if (rawId == null || rawId.isBlank()) return fallback;
        ItemStackTemplate resolved = ItemsRepo.resolveTemplate(rawId);
        return resolved != null ? resolved : fallback;
    }

    private static <S> @Nullable ItemStackTemplate resolveStatefulTemplate(
            @NotNull Stateful<S> stateful,
            @Nullable ItemStackTemplate fallback
    ) {
        ItemStackTemplate resolved = stateful.source()
                .map(source -> switch (source) {
                    case Direct(ItemStackTemplate template) -> template;
                    case ById(var id) -> resolveId(id.get(), fallback);
                    case Stateful<?> ignored -> throw new IllegalStateException("Stateful ItemRef cannot nest another Stateful as its source");
                })
                .orElse(fallback);

        if (resolved == null) return null;

        S state = stateful.state().get();
        for (StateItemGroup<S> group : stateful.groups()) {
            if (group.contains(resolved)) return group.forState(state, resolved);
        }
        return resolved;
    }

    static @NotNull ItemRef of(@NotNull ItemStackTemplate template) {
        return new Direct(template);
    }

    static @NotNull ItemRef of(@NotNull ItemStack stack) {
        return new Direct(ItemStackTemplate.fromNonEmptyStack(stack));
    }

    static @NotNull ItemRef of(@NotNull String id) {
        return new ById(() -> id);
    }

    static @NotNull ItemRef of(@NotNull Supplier<@Nullable String> id) {
        return new ById(id);
    }

    @SafeVarargs
    static <S> @NotNull ItemRef of(
            @NotNull ItemRef source,
            @NotNull Supplier<S> state,
            @NotNull StateItemGroup<S>... groups
    ) {
        return new Stateful<>(Optional.of(source), state, List.of(groups));
    }

    static <S> @NotNull ItemRef of(@NotNull Supplier<S> state, @NotNull StateItemGroup<S> group) {
        return Stateful.of(state, List.of(group));
    }

    @SafeVarargs
    static <S> @NotNull ItemRef of(@NotNull Supplier<S> state, @NotNull StateItemGroup<S>... groups) {
        return Stateful.of(state, List.of(groups));
    }
}
