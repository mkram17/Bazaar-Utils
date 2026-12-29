package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.utils.io.FileIO;
import com.github.mkram17.bazaarutils.utils.io.MarkdownIO;
import com.github.mkram17.bazaarutils.utils.io.YamlIO;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Package-private renderers for {@link DebugDocument}:
 * <ul>
 *   <li>{@link #toPlainBody(DebugDocument)} / {@link #toMarkdown(DebugDocument)} — zero Minecraft allocations via {@link YamlIO} and {@link MarkdownIO}.</li>
 *   <li>{@link #toChatComponent(DebugDocument, String)} — Catppuccin Mocha interactive chat output using cached {@link Palette} styles.</li>
 * </ul>
 */
final class DebugRenderer {
    enum Palette {
        GREEN(0xa6e3a1),
        BLUE(0x89b4fa),
        LAVENDER(0xb4befe),
        RED(0xf38ba8),
        PEACH(0xfab387),
        YELLOW(0xf9e2af),
        TEAL(0x94e2d5),
        MAUVE(0xcba6f7),
        TEXT(0xcdd6f4),
        SUBTEXT0(0xa6adc8),
        OVERLAY0(0x6c7086);

        private static final @NotNull Palette @NotNull [] DEPTH_ORDER = {BLUE, MAUVE, TEAL, GREEN, PEACH, YELLOW};

        private final @NotNull Style style;
        private final @NotNull Style underlined;

        Palette(int rgb) {
            this.style = Style.EMPTY.withColor(rgb).withItalic(false);
            this.underlined = this.style.withUnderlined(true);
        }

        @NotNull Style style() {
            return style;
        }

        @NotNull Style underlined() {
            return underlined;
        }

        @NotNull MutableComponent literal(@NotNull String text) {
            return Component.literal(text).withStyle(style);
        }

        static @NotNull Palette forDepth(int depth) {
            return DEPTH_ORDER[Math.floorMod(depth, DEPTH_ORDER.length)];
        }
    }

    private DebugRenderer() {}

    // ── Entrypoints ───────────────────────────────────────────────────────────

    static @NotNull String toPlainBody(@NotNull DebugDocument document) {
        StringBuilder out = YamlIO.beginHeader(document.title());
        appendPlainNodes(out, document.nodes(), 0);
        return out.toString();
    }

    static @NotNull String toMarkdown(@NotNull DebugDocument document) {
        return MarkdownIO.fence(FileIO.Format.YAML, toPlainBody(document));
    }

    static @NotNull Component toChatComponent(
            @NotNull DebugDocument document,
            @Nullable String dumpId
    ) {
        MutableComponent root = Palette.GREEN.literal(document.title());

        appendChatNodes(root, document.nodes(), 0);

        if (dumpId != null && !dumpId.isBlank()) {
            Style copyCommandStyle = runCommandStyle("/bu debug copy " + dumpId, "Click to copy dump " + dumpId);
            root.append(Component.literal("\n"))
                    .append(Component.literal("[Copy full dump]")
                            .withStyle(Palette.BLUE.underlined())
                            .withStyle(copyCommandStyle));
        }

        return root;
    }

    // ── Plain YAML Traversal ──────────────────────────────────────────────────

    private static void appendPlainNodes(@NotNull StringBuilder out, @NotNull List<DebugDocument.Node> nodes, int depth) {
        for (DebugDocument.Node node : nodes) {
            switch (node) {
                case DebugDocument.Node.Field field ->
                        YamlIO.appendKeyValue(out, depth, field.name(), field.value().plainText());

                case DebugDocument.Node.Section section -> {
                    YamlIO.appendSectionHeader(out, depth, section.title());
                    appendPlainNodes(out, section.children(), depth + 1);
                }

                case DebugDocument.Node.ItemList itemList -> {
                    int itemDepth = depth;
                    if (!itemList.title().isEmpty()) {
                        YamlIO.appendSectionHeader(out, depth, itemList.title());
                        itemDepth = depth + 1;
                    }
                    for (DebugDocument.Node.Item item : itemList.items()) {
                        YamlIO.appendListItem(out, itemDepth, item.value().plainText());
                        if (!item.children().isEmpty()) {
                            appendPlainNodes(out, item.children(), itemDepth + 1);
                        }
                    }
                }

                case DebugDocument.Node.Embedded embedded -> {
                    YamlIO.appendSectionHeader(out, depth, embedded.document().title());
                    appendPlainNodes(out, embedded.document().nodes(), depth + 1);
                }
            }
        }
    }

    // ── Chat Component Traversal ──────────────────────────────────────────────

    private static void appendChatNodes(@NotNull MutableComponent root, @NotNull List<DebugDocument.Node> nodes, int depth) {
        for (DebugDocument.Node node : nodes) {
            switch (node) {
                case DebugDocument.Node.Field field -> {
                    String plain = field.name() + ": " + field.value().plainText();
                    MutableComponent line = Palette.SUBTEXT0.literal(field.name() + ": ")
                            .append(renderValue(field.value()));
                    applyLineInteraction(line, plain, field.action());
                    appendChatLine(root, depth, line);
                }

                case DebugDocument.Node.Section section -> {
                    String headerPlain = section.title() + ":";
                    MutableComponent header = Palette.LAVENDER.literal(headerPlain)
                            .withStyle(copyStyle(headerPlain, "Click to copy"));
                    appendChatLine(root, depth, header);
                    appendChatNodes(root, section.children(), depth + 1);
                }

                case DebugDocument.Node.ItemList itemList -> {
                    int itemDepth = depth;
                    if (!itemList.title().isEmpty()) {
                        String headerPlain = itemList.title() + ":";
                        MutableComponent header = Palette.LAVENDER.literal(headerPlain)
                                .withStyle(copyStyle(headerPlain, "Click to copy"));
                        appendChatLine(root, depth, header);
                        itemDepth = depth + 1;
                    }

                    for (DebugDocument.Node.Item item : itemList.items()) {
                        String plain = "- " + item.value().plainText();
                        MutableComponent line = Palette.forDepth(itemDepth).literal("- ")
                                .append(renderValue(item.value()));
                        applyLineInteraction(line, plain, item.action());

                        appendChatLine(root, itemDepth, line);
                        if (!item.children().isEmpty()) {
                            appendChatNodes(root, item.children(), itemDepth + 1);
                        }
                    }
                }

                case DebugDocument.Node.Embedded embedded -> {
                    MutableComponent header = Palette.GREEN.literal(embedded.document().title());
                    appendChatLine(root, depth, header);
                    appendChatNodes(root, embedded.document().nodes(), depth + 1);
                }
            }
        }
    }

    private static void appendChatLine(@NotNull MutableComponent root, int depth, @NotNull Component line) {
        root.append(Component.literal("\n" + "  ".repeat(depth)));
        root.append(line);
    }

    private static void applyLineInteraction(
            @NotNull MutableComponent line,
            @NotNull String plainCopy,
            @Nullable DebugDocument.ActionLink action
    ) {
        if (action != null) {
            line.append(Component.literal(" " + action.label())
                            .withStyle(Palette.BLUE.underlined()))
                    .withStyle(runCommandStyle(action.command(), action.hover()));
        } else {
            line.withStyle(copyStyle(plainCopy, "Click to copy line"));
        }
    }

    private static @NotNull Component renderValue(@NotNull DebugDocument.Node.Value value) {
        if (value.kind() == DebugDocument.Node.ValueKind.COMPONENT && value.richComponent() != null) {
            return value.suffix().isEmpty()
                    ? value.richComponent()
                    : value.richComponent().copy()
                            .append(Palette.TEXT.literal(value.suffix()));
        }

        return value.kind().palette().literal(value.plainText());
    }

    // ── Styles ────────────────────────────────────────────────────────────────

    private static @NotNull Style copyStyle(@NotNull String text, @NotNull String hoverHint) {
        return Style.EMPTY
                .withClickEvent(new ClickEvent.CopyToClipboard(text))
                .withHoverEvent(new HoverEvent.ShowText(Palette.SUBTEXT0.literal(hoverHint)));
    }

    private static @NotNull Style runCommandStyle(@NotNull String command, @NotNull String hoverHint) {
        return Style.EMPTY
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Palette.SUBTEXT0.literal(hoverHint)));
    }
}
