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

import java.util.List;

@GenerateCodec
@CodecKey("bazaarutils:add_list")
public record AddListPatch(@NotNull String path, @NotNull List<JsonElement> inserts) implements Patch {

    public static final Identifier ID = Identifier.fromNamespaceAndPath("bazaarutils", "add_list");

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
            inserts.forEach(arr::add);
        }
    }
}
