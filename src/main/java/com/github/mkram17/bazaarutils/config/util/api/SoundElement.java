package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.config.util.api.annotations.SoundTag;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundsRepo;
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

public final class SoundElement implements ResourcefulConfigEntryElement {
    private final ResourcefulConfigEntryElement delegate;
    private final SoundsRepo.SoundFilter filter;

    private SoundElement(@NotNull ResourcefulConfigEntryElement delegate, @NotNull SoundsRepo.SoundFilter filter) {
        this.delegate = delegate;
        this.filter = filter;
    }

    public static @Nullable SoundElement wrap(@NotNull ResourcefulConfigElement element) {
        if (!(element instanceof ResourcefulConfigEntryElement entry)) return null;
        if (!(entry.entry() instanceof ResourcefulConfigValueEntry value)) return null;
        if (value.type() != EntryType.STRING) return null;

        Field field = ConfigEntryFields.resolveField(entry);
        if (field == null) return null;

        String[] rawTags = field.isAnnotationPresent(SoundTag.class)
                ? field.getAnnotation(SoundTag.class).value()
                : new String[0];

        return new SoundElement(entry, SoundsRepo.SoundFilter.parse(rawTags));
    }

    public @NotNull ResourcefulConfigValueEntry valueEntry() {
        return (ResourcefulConfigValueEntry) delegate.entry();
    }

    public @NotNull SoundsRepo.SoundFilter filter() {
        return filter;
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
