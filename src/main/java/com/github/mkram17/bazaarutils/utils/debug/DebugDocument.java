package com.github.mkram17.bazaarutils.utils.debug;

import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Immutable, side-effect-free debug dump document and its AST nodes.
 * Constructed via {@link DebugBuilder} and rendered by {@link DebugRenderer}.
 */
public record DebugDocument(
        @NotNull String title,
        @NotNull List<Node> nodes
) {
    public DebugDocument {
        nodes = List.copyOf(nodes);
    }

    public static @NotNull DebugDocument bundle(@NotNull String title, @NotNull List<DebugDocument> documents) {
        List<Node> embedded = documents.stream()
                .<Node>map(Node.Embedded::new)
                .toList();

        return new DebugDocument(title, embedded);
    }

    public @NotNull String toPlainBody() {
        return DebugRenderer.toPlainBody(this);
    }

    public @NotNull String toFencedMarkdown() {
        return DebugRenderer.toMarkdown(this);
    }

    public @NotNull Component toChatComponent(@Nullable String dumpId) {
        return DebugRenderer.toChatComponent(this, dumpId);
    }

    /**
     * Interactive command link attached to a {@link Node.Field} or {@link Node.Item}.
     * Rendered as a clickable run-command suffix in chat and omitted from plain Markdown exports.
     */
    public record ActionLink(
            @NotNull String label,
            @NotNull String command,
            @NotNull String hover
    ) {
        public static @NotNull ActionLink runCommand(
                @NotNull String label,
                @NotNull String command,
                @NotNull String hover
        ) {
            return new ActionLink(label, command, hover);
        }
    }

    /** Immutable AST node hierarchy for {@link DebugDocument}. */
    public sealed interface Node permits Node.Field, Node.Section, Node.ItemList, Node.Embedded {
        enum ValueKind {
            NULL(DebugRenderer.Palette.OVERLAY0),
            PLACEHOLDER(DebugRenderer.Palette.OVERLAY0),
            BOOLEAN_TRUE(DebugRenderer.Palette.GREEN),
            BOOLEAN_FALSE(DebugRenderer.Palette.RED),
            NUMBER(DebugRenderer.Palette.TEAL),
            ENUM(DebugRenderer.Palette.PEACH),
            INSTANT(DebugRenderer.Palette.YELLOW),
            DESCRIBABLE(DebugRenderer.Palette.LAVENDER),
            STRING(DebugRenderer.Palette.GREEN),
            COMPONENT(DebugRenderer.Palette.TEXT),
            OTHER(DebugRenderer.Palette.TEXT);

            private final @NotNull DebugRenderer.Palette palette;

            ValueKind(@NotNull DebugRenderer.Palette palette) {
                this.palette = palette;
            }

            @NotNull DebugRenderer.Palette palette() {
                return palette;
            }
        }

        /** Normalized scalar value preserving its semantic kind for styled rendering without eager MC allocations. */
        record Value(
                @NotNull ValueKind kind,
                @NotNull String text,
                @Nullable Component richComponent,
                @NotNull String suffix
        ) {
            public @NotNull String plainText() {
                return text + suffix;
            }

            static @NotNull Value placeholder(@NotNull String text) {
                return new Value(ValueKind.PLACEHOLDER, text, null, "");
            }
        }

        record Field(
                @NotNull String name,
                @NotNull Value value,
                @Nullable ActionLink action
        ) implements Node {}

        record Section(
                @NotNull String title,
                @NotNull List<Node> children
        ) implements Node {
            public Section {
                children = List.copyOf(children);
            }
        }

        record ItemList(
                @NotNull String title,
                @NotNull List<Item> items
        ) implements Node {
            public ItemList {
                items = List.copyOf(items);
            }
        }

        /** A single entry inside an {@link ItemList}, optionally carrying an {@link ActionLink} and nested children. */
        record Item(
                @NotNull Value value,
                @Nullable ActionLink action,
                @NotNull List<Node> children
        ) {
            public Item {
                children = List.copyOf(children);
            }
        }

        /** Child {@link DebugDocument} embedded inside a bundle or error report at +1 indentation. */
        record Embedded(@NotNull DebugDocument document) implements Node {}
    }
}
