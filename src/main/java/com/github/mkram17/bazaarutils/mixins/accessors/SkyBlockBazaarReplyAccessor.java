package com.github.mkram17.bazaarutils.mixins.accessors;

import net.hypixel.api.reply.skyblock.SkyBlockBazaarReply;
import org.jspecify.annotations.NullMarked;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes {@code lastUpdated} on Hypixel's {@link SkyBlockBazaarReply} (third-party library,
 * {@code remap = false}) for {@code BazaarApiConverter}.
 */
@NullMarked
@Mixin(value = SkyBlockBazaarReply.class, remap = false)
public interface SkyBlockBazaarReplyAccessor {
    @Accessor("lastUpdated")
    long bazaarutils$getLastUpdated();
}
