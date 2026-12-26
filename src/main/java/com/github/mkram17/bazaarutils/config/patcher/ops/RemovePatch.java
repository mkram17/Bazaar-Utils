package com.github.mkram17.bazaarutils.config.patcher.ops;

import com.github.mkram17.bazaarutils.config.patcher.Patch;
import com.github.mkram17.bazaarutils.utils.JsonUtils;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.CodecKey;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

@GenerateCodec
@CodecKey("bazaarutils:remove")
public record RemovePatch(@NotNull String path) implements Patch {

    public static final Identifier ID = Identifier.fromNamespaceAndPath("bazaarutils", "remove");

    @Override
    public Identifier id() { return ID; }

    @Override
    public void patch(JsonObject json) {
        String parent = path.contains(".") ? path.substring(0, path.lastIndexOf('.')) : "";
        String name = path.substring(path.lastIndexOf('.') + 1);

        JsonElement obj = JsonUtils.getPath(json, parent);

        if (obj != null && obj.isJsonObject()) {
            obj.getAsJsonObject().remove(name);
        }
    }
}
