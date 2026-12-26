package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.config.util.api.annotations.ContainerSlot;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.function.Predicate;

public final class SlotElement implements ResourcefulConfigEntryElement {
    private final ResourcefulConfigEntryElement delegate;
    private final int rows;
    private final int cols;
    private final SlotProvider provider;

    private SlotElement(@NotNull ResourcefulConfigEntryElement delegate, int rows, int cols, @NotNull SlotProvider provider) {
        this.delegate = delegate;
        this.rows = rows;
        this.cols = cols;
        this.provider = provider;
    }

    public static @Nullable SlotElement wrap(@NotNull ResourcefulConfigElement element) {
        if (!(element instanceof ResourcefulConfigEntryElement entry)) return null;
        if (!(entry.entry() instanceof ResourcefulConfigValueEntry value)) return null;
        if (value.type() != EntryType.INTEGER) return null;

        Field field = ConfigEntryFields.resolveField(entry);
        if (field == null || !field.isAnnotationPresent(ContainerSlot.class)) return null;

        ContainerSlot options = field.getAnnotation(ContainerSlot.class);
        SlotProvider provider = SlotProviders.get(options.provider());

        return new SlotElement(entry, options.rows(), options.cols(), provider);
    }

    public int rows() {
        return rows;
    }

    public int cols() {
        return cols;
    }

    public int totalSlots() {
        return rows * cols;
    }

    public @NotNull SlotProvider provider() {
        return provider;
    }

    public @NotNull ResourcefulConfigValueEntry valueEntry() {
        return (ResourcefulConfigValueEntry) delegate.entry();
    }

    public @NotNull Component title() {
        return delegate.entry().options().title().toComponent();
    }

    public @NotNull Component description() {
        return delegate.entry().options().comment().toComponent();
    }

    @Override
    public ResourcefulConfigEntry entry() {
        return delegate.entry();
    }

    @Override
    public String id() {
        return delegate.id();
    }

    @Override
    public Identifier renderer() {
        return delegate.renderer();
    }

    @Override
    public boolean isHidden() {
        return delegate.isHidden();
    }

    @Override
    public boolean search(Predicate<String> predicate) {
        return delegate.search(predicate);
    }
}
