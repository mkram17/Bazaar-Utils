package com.github.mkram17.bazaarutils.config.patcher;

import com.github.mkram17.bazaarutils.config.patcher.ops.AddListPatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.AddPatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.CompoundPatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.MovePatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.RemovePatch;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateDispatchCodec;

import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.NullMarked;

import java.util.function.UnaryOperator;

@NullMarked
@GenerateDispatchCodec(subtypes = {
        MovePatch.class,
        RemovePatch.class,
        CompoundPatch.class,
        AddPatch.class,
        AddListPatch.class
})
public interface Patch extends UnaryOperator<JsonObject> {
    Codec<Patch> CODEC = PatchCodec.CODEC;

    Identifier id();

    void patch(JsonObject json);

    @Override
    default JsonObject apply(JsonObject json) {
        patch(json);
        return json;
    }
}
