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
@CodecKey("bazaarutils:move")
public record MovePatch(@NotNull String from, @NotNull String to) implements Patch {

    public static final Identifier ID = Identifier.fromNamespaceAndPath("bazaarutils", "move");

    @Override
    public Identifier id() { return ID; }

    @Override
    public void patch(JsonObject json) {
        JsonElement fromParent = JsonUtils.getPath(json, from.contains(".") ? from.substring(0, from.lastIndexOf('.')) : "");

        if (fromParent == null || !fromParent.isJsonObject()) {
            return;
        }

        String fromKey = from.substring(from.lastIndexOf('.') + 1);
        JsonElement value = fromParent.getAsJsonObject().remove(fromKey);

        if (value == null) {
            return;
        }

        JsonObject toParent = JsonUtils.getOrCreatePath(json, to.contains(".") ? to.substring(0, to.lastIndexOf('.')) : "");
        String toKey = to.substring(to.lastIndexOf('.') + 1);

        toParent.add(toKey, value);
    }
}
