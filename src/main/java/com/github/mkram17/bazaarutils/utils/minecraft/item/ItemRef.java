package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.utils.minecraft.item.groups.StateItemGroup;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

@NullMarked
public sealed interface ItemRef {
    record Direct(ItemStackTemplate template) implements ItemRef {}

    record ById(Supplier<@Nullable String> id) implements ItemRef {}

    record Stateful<S>(
            Optional<ItemRef> source,
            Supplier<S> state,
            List<StateItemGroup<S>> groups
    ) implements ItemRef {
        static <S> Stateful<S> of(Supplier<S> state, List<StateItemGroup<S>> groups) {
            return new Stateful<>(Optional.empty(), state, groups);
        }
    }

    /**
     * Resolves this reference to an immutable {@link ItemStackTemplate}, or {@link Optional#empty()}
     * when a {@link ById} lookup misses {@link ItemsRepo} or a {@link Stateful} reference has no source
     * and no matching group.
     */
    default Optional<ItemStackTemplate> resolveTemplate() {
        return resolveTemplate(null);
    }

    default Optional<ItemStackTemplate> resolveTemplate(@Nullable ItemStackTemplate fallback) {
        return switch (this) {
            case Direct(ItemStackTemplate template) -> Optional.of(template);
            case ById(var id) -> Optional.ofNullable(resolveId(id.get(), fallback));
            case Stateful<?> stateful -> Optional.ofNullable(resolveStatefulTemplate(stateful, fallback));
        };
    }

    default Optional<ItemStack> resolveStack() {
        return resolveTemplate().map(ItemStackTemplate::create);
    }

    private static @Nullable ItemStackTemplate resolveId(@Nullable String rawId, @Nullable ItemStackTemplate fallback) {
        if (rawId == null || rawId.isBlank()) return fallback;
        ItemStackTemplate resolved = ItemsRepo.resolveTemplate(rawId);

        return resolved != null ? resolved : fallback;
    }

    private static <S> @Nullable ItemStackTemplate resolveStatefulTemplate(
            Stateful<S> stateful,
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

    static ItemRef of(ItemStackTemplate template) {
        return new Direct(template);
    }

    static ItemRef of(ItemStack stack) {
        return new Direct(ItemStackTemplate.fromNonEmptyStack(stack));
    }

    static ItemRef of(String id) {
        return new ById(() -> id);
    }

    static ItemRef of(Supplier<@Nullable String> id) {
        return new ById(id);
    }

    @SafeVarargs
    static <S> ItemRef of(
            ItemRef source,
            Supplier<S> state,
            StateItemGroup<S>... groups
    ) {
        return new Stateful<>(Optional.of(source), state, List.of(groups));
    }

    static <S> ItemRef of(Supplier<S> state, StateItemGroup<S> group) {
        return Stateful.of(state, List.of(group));
    }

    @SafeVarargs
    static <S> ItemRef of(Supplier<S> state, StateItemGroup<S>... groups) {
        return Stateful.of(state, List.of(groups));
    }
}
