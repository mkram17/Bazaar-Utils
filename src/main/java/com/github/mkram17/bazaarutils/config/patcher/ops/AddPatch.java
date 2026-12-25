package com.github.mkram17.bazaarutils.config.patcher.ops;

import com.github.mkram17.bazaarutils.config.patcher.Patch;
import com.github.mkram17.bazaarutils.utils.JsonUtils;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.CodecKey;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

@GenerateCodec
@CodecKey("bazaarutils:add")
public record AddPatch(@NotNull String path, @NotNull JsonElement insert) implements Patch {

    public static final Identifier ID = Identifier.fromNamespaceAndPath("bazaarutils", "add");

    @Override
    public Identifier id() { return ID; }

    @Override
    public void patch(JsonObject json) {
        JsonElement parent = JsonUtils.getPath(json, path.substring(0, path.lastIndexOf('.')));

        String field = path.substring(path.lastIndexOf('.') + 1);

        if (parent == null || !parent.isJsonObject()) {
            return;
        }

        JsonElement element = parent.getAsJsonObject().get(field);

        if (element instanceof JsonArray arr) {
            arr.add(insert);
        }
    }
}
