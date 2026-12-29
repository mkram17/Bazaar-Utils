package com.github.mkram17.bazaarutils.utils.io;

import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.helpers.McClient;

import java.nio.file.Path;
import java.util.Locale;

/**
 * Clipboard copy helpers with OOM protection and clickable {@code [Open file]} chat feedback.
 */
public final class ClipboardIO {
    private ClipboardIO() {}

    /** Attempts to copy {@code content} to the system clipboard, returning {@code false} on runtime/OOM failure. */
    public static boolean copy(@NotNull String content) {
        try {
            McClient.INSTANCE.setClipboard(content);
            return true;
        } catch (OutOfMemoryError | RuntimeException failure) {
            return false;
        }
    }

    /** Copies {@code content} to the clipboard and sends chat feedback containing an {@code [Open file]} link. */
    public static void copyWithFeedback(
            @NotNull Path filePath,
            @NotNull String content,
            @NotNull String label
    ) {
        boolean copied;
        try {
            McClient.INSTANCE.setClipboard(content);
            copied = true;
        } catch (OutOfMemoryError | RuntimeException failure) {
            copied = false;
            PlayerChat.warn("Failed to copy " + label + " to clipboard (" + failure.getClass().getSimpleName() + ").");
        }

        Component openFileLink = openFileLink(filePath);
        if (copied) {
            String summary = String.format(Locale.US, "Copied %s (%,d chars) to clipboard. ", label, content.length());
            PlayerChat.info(Component.literal(summary).append(openFileLink));
        } else {
            PlayerChat.info(Component.literal("Saved on disk: ").append(openFileLink));
        }
    }

    public static @NotNull Component openFileLink(@NotNull Path filePath) {
        String openPath = filePath.toAbsolutePath().toString();

        return Component.literal("[Open file]")
                .withStyle(style -> style
                        .withColor(ChatFormatting.AQUA)
                        .withUnderlined(true)
                        .withClickEvent(new ClickEvent.OpenFile(openPath))
                        .withHoverEvent(new HoverEvent.ShowText(
                                Component.literal("Open " + filePath.getFileName()))));
    }
}
