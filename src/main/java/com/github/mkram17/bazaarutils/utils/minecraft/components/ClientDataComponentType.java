package com.github.mkram17.bazaarutils.utils.minecraft.components;

import com.mojang.serialization.Codec;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Unregistered, purely client-side {@link DataComponentType} for visual-only {@code ItemStack}
 * patches.
 *
 * <p>Because {@code ItemStack}, {@code PatchedDataComponentMap}, and {@code DataComponentPatch}
 * key components by object identity, client-only render tags do not need to be registered in
 * {@code BuiltInRegistries.DATA_COMPONENT_TYPE} (which Fabric marks as synced/validated). Leaving
 * {@link #codec()} {@code null} marks this type {@linkplain #isTransient() transient} so
 * {@code DataComponentPatch.CODEC} strips it automatically on NBT/JSON serialization, and
 * {@link #streamCodec()} fails fast if a visual stack is ever accidentally sent over the network.
 */
@NullMarked
public final class ClientDataComponentType<T> implements DataComponentType<T> {
    private final Identifier id;
    private final StreamCodec<RegistryFriendlyByteBuf, T> streamCodec;

    public ClientDataComponentType(Identifier id) {
        this.id = id;
        this.streamCodec = StreamCodec.of(
                (buf, value) -> {
                    throw new UnsupportedOperationException("Client-only DataComponentType cannot be network-encoded: " + id);
                },
                buf -> {
                    throw new UnsupportedOperationException("Client-only DataComponentType cannot be network-decoded: " + id);
                }
        );
    }

    public Identifier id() {
        return id;
    }

    @Override
    public @Nullable Codec<T> codec() {
        return null;
    }

    @Override
    public boolean ignoreSwapAnimation() {
        return true;
    }

    @Override
    public StreamCodec<? super RegistryFriendlyByteBuf, T> streamCodec() {
        return streamCodec;
    }

    @Override
    public String toString() {
        return id.toString();
    }
}
