package com.github.mkram17.bazaarutils.config.patcher.ops;

import com.github.mkram17.bazaarutils.config.patcher.Patch;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.CodecKey;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

import java.util.List;

@GenerateCodec
@CodecKey("bazaarutils:compound")
public record CompoundPatch(@NotNull List<Patch> patches) implements Patch {

    public static final Identifier ID = Identifier.fromNamespaceAndPath("bazaarutils", "compound");

    @Override
    public Identifier id() { return ID; }

    @Override
    public void patch(JsonObject json) {
        patches.forEach(patch -> patch.patch(json));
    }
}
