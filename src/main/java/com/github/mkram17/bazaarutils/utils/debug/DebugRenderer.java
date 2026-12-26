package com.github.mkram17.bazaarutils.utils.debug;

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
 *   <li>{@link #toPlainBody(DebugDocument)} / {@link #toMarkdown(DebugDocument)} — zero Minecraft allocations.</li>
 *   <li>{@link #toChatComponent(DebugDocument, String)} — Catppuccin Mocha interactive chat output.</li>
 * </ul>
 */
final class DebugRenderer {
    static final int GREEN = 0xa6e3a1;
    static final int BLUE = 0x89b4fa;
    static final int LAVENDER = 0xb4befe;
    static final int RED = 0xf38ba8;
    static final int PEACH = 0xfab387;
    static final int YELLOW = 0xf9e2af;
    static final int TEAL = 0x94e2d5;
    static final int MAUVE = 0xcba6f7;
    static final int TEXT = 0xcdd6f4;
    static final int SUBTEXT0 = 0xa6adc8;
    static final int OVERLAY0 = 0x6c7086;

    private static final int[] DEPTH_COLORS = {BLUE, MAUVE, TEAL, GREEN, PEACH, YELLOW};

    private DebugRenderer() {}

    // ── Entrypoints ───────────────────────────────────────────────────────────

    static @NotNull String toPlainBody(@NotNull DebugDocument document) {
        StringBuilder out = new StringBuilder("# ").append(document.title());
        appendPlainNodes(out, document.nodes(), 0);
        return out.toString();
    }

    static @NotNull String toMarkdown(@NotNull DebugDocument document) {
        return "```yaml\n" + toPlainBody(document).replace("```", "``\u200B`") + "\n```";
    }

    static @NotNull Component toChatComponent(
            @NotNull DebugDocument document,
            @Nullable String dumpId
    ) {
        MutableComponent root = Component.literal(document.title())
                .withStyle(colorStyle(GREEN));

        appendChatNodes(root, document.nodes(), 0);

        if (dumpId != null && !dumpId.isBlank()) {
            Style copyCommandStyle = runCommandStyle("/bu debug copy " + dumpId, "Click to copy dump " + dumpId);
            root.append(Component.literal("\n"))
                    .append(Component.literal("[Copy full dump]")
                            .withStyle(colorStyle(BLUE).withUnderlined(true))
                            .withStyle(copyCommandStyle));
        }

        return root;
    }

    // ── Plain Markdown Traversal ──────────────────────────────────────────────

    private static void appendPlainNodes(@NotNull StringBuilder out, @NotNull List<DebugDocument.Node> nodes, int depth) {
        for (DebugDocument.Node node : nodes) {
            switch (node) {
                case DebugDocument.Node.Field field ->
                        appendPlainLine(out, depth, field.name() + ": " + field.value().plainText());

                case DebugDocument.Node.Section section -> {
                    appendPlainLine(out, depth, section.title() + ":");
                    appendPlainNodes(out, section.children(), depth + 1);
                }

                case DebugDocument.Node.ItemList itemList -> {
                    int itemDepth = depth;
                    if (!itemList.title().isEmpty()) {
                        appendPlainLine(out, depth, itemList.title() + ":");
                        itemDepth = depth + 1;
                    }
                    for (DebugDocument.Node.Item item : itemList.items()) {
                        appendPlainLine(out, itemDepth, "- " + item.value().plainText());
                        if (!item.children().isEmpty()) {
                            appendPlainNodes(out, item.children(), itemDepth + 1);
                        }
                    }
                }

                case DebugDocument.Node.Embedded embedded -> {
                    appendPlainLine(out, depth, embedded.document().title() + ":");
                    appendPlainNodes(out, embedded.document().nodes(), depth + 1);
                }
            }
        }
    }

    private static void appendPlainLine(@NotNull StringBuilder out, int depth, @NotNull String line) {
        out.append('\n').append("  ".repeat(depth)).append(line);
    }

    // ── Chat Component Traversal ──────────────────────────────────────────────

    private static void appendChatNodes(@NotNull MutableComponent root, @NotNull List<DebugDocument.Node> nodes, int depth) {
        for (DebugDocument.Node node : nodes) {
            switch (node) {
                case DebugDocument.Node.Field field -> {
                    String plain = field.name() + ": " + field.value().plainText();
                    MutableComponent line = Component.literal(field.name() + ": ")
                            .withStyle(colorStyle(SUBTEXT0))
                            .append(renderValue(field.value()));
                    applyLineInteraction(line, plain, field.action());
                    appendChatLine(root, depth, line);
                }

                case DebugDocument.Node.Section section -> {
                    String headerPlain = section.title() + ":";
                    MutableComponent header = Component.literal(headerPlain)
                            .withStyle(colorStyle(LAVENDER))
                            .withStyle(copyStyle(headerPlain, "Click to copy"));
                    appendChatLine(root, depth, header);
                    appendChatNodes(root, section.children(), depth + 1);
                }

                case DebugDocument.Node.ItemList itemList -> {
                    int itemDepth = depth;
                    if (!itemList.title().isEmpty()) {
                        String headerPlain = itemList.title() + ":";
                        MutableComponent header = Component.literal(headerPlain)
                                .withStyle(colorStyle(LAVENDER))
                                .withStyle(copyStyle(headerPlain, "Click to copy"));
                        appendChatLine(root, depth, header);
                        itemDepth = depth + 1;
                    }

                    for (DebugDocument.Node.Item item : itemList.items()) {
                        String plain = "- " + item.value().plainText();
                        MutableComponent line = bulletComponent(itemDepth)
                                .append(renderValue(item.value()));
                        applyLineInteraction(line, plain, item.action());

                        appendChatLine(root, itemDepth, line);
                        if (!item.children().isEmpty()) {
                            appendChatNodes(root, item.children(), itemDepth + 1);
                        }
                    }
                }

                case DebugDocument.Node.Embedded embedded -> {
                    MutableComponent header = Component.literal(embedded.document().title())
                            .withStyle(colorStyle(GREEN));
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
                            .withStyle(colorStyle(BLUE).withUnderlined(true)))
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
                            .append(Component.literal(value.suffix()).withStyle(colorStyle(TEXT)));
        }

        int color = switch (value.kind()) {
            case NULL -> OVERLAY0;
            case BOOLEAN_TRUE, STRING -> GREEN;
            case BOOLEAN_FALSE -> RED;
            case NUMBER -> TEAL;
            case ENUM -> PEACH;
            case INSTANT -> YELLOW;
            case DESCRIBABLE -> LAVENDER;
            case COMPONENT, OTHER -> TEXT;
        };

        return Component.literal(value.plainText()).withStyle(colorStyle(color));
    }

    // ── Styles ────────────────────────────────────────────────────────────────

    private static @NotNull MutableComponent bulletComponent(int depth) {
        int color = DEPTH_COLORS[Math.floorMod(depth, DEPTH_COLORS.length)];
        return Component.literal("- ").withStyle(colorStyle(color));
    }

    static @NotNull Style colorStyle(int rgb) {
        return Style.EMPTY.withColor(rgb).withItalic(false);
    }

    private static @NotNull Style copyStyle(@NotNull String text, @NotNull String hoverHint) {
        return Style.EMPTY
                .withClickEvent(new ClickEvent.CopyToClipboard(text))
                .withHoverEvent(new HoverEvent.ShowText(
                        Component.literal(hoverHint).withStyle(colorStyle(SUBTEXT0))));
    }

    private static @NotNull Style runCommandStyle(@NotNull String command, @NotNull String hoverHint) {
        return Style.EMPTY
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(
                        Component.literal(hoverHint).withStyle(colorStyle(SUBTEXT0))));
    }
}
