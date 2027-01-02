package com.github.mkram17.bazaarutils.config.patcher.ops;

import com.github.mkram17.bazaarutils.config.patcher.Patch;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.CodecKey;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.github.mkram17.bazaarutils.utils.io.JsonIO;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.NullMarked;

@NullMarked
@GenerateCodec
@CodecKey("bazaarutils:remove")
public record RemovePatch(String path) implements Patch {

    public static final Identifier ID = Identifier.fromNamespaceAndPath("bazaarutils", "remove");

    @Override
    public Identifier id() { return ID; }

    @Override
    public void patch(JsonObject json) {
        String parent = path.contains(".") ? path.substring(0, path.lastIndexOf('.')) : "";
        String name = path.substring(path.lastIndexOf('.') + 1);

        JsonElement obj = JsonIO.getPath(json, parent);

        if (obj != null && obj.isJsonObject()) {
            obj.getAsJsonObject().remove(name);
        }
    }
}
