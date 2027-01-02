package com.github.mkram17.bazaarutils.utils.debug;

import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Immutable, side-effect-free debug dump document and its AST nodes.
 * Constructed via {@link DebugBuilder} and rendered by {@link DebugRenderer}.
 */
@NullMarked
public record DebugDocument(
        String title,
        List<Node> nodes
) {
    public DebugDocument {
        nodes = List.copyOf(nodes);
    }

    public static DebugDocument bundle(String title, List<DebugDocument> documents) {
        List<Node> embedded = documents.stream()
                .<Node>map(Node.Embedded::new)
                .toList();

        return new DebugDocument(title, embedded);
    }

    public String toPlainBody() {
        return DebugRenderer.toPlainBody(this);
    }

    public String toFencedMarkdown() {
        return DebugRenderer.toMarkdown(this);
    }

    public Component toChatComponent(@Nullable String dumpId) {
        return DebugRenderer.toChatComponent(this, dumpId);
    }

    /**
     * Interactive command link attached to a {@link Node.Field} or {@link Node.Item}.
     * Rendered as a clickable run-command suffix in chat and omitted from plain Markdown exports.
     */
    public record ActionLink(
            String label,
            String command,
            String hover
    ) {
        public static ActionLink runCommand(
                String label,
                String command,
                String hover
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

            private final DebugRenderer.Palette palette;

            ValueKind(DebugRenderer.Palette palette) {
                this.palette = palette;
            }

            DebugRenderer.Palette palette() {
                return palette;
            }
        }

        /** Normalized scalar value preserving its semantic kind for styled rendering without eager MC allocations. */
        record Value(
                ValueKind kind,
                String text,
                @Nullable Component richComponent,
                String suffix
        ) {
            public String plainText() {
                return text + suffix;
            }

            static Value placeholder(String text) {
                return new Value(ValueKind.PLACEHOLDER, text, null, "");
            }
        }

        record Field(
                String name,
                Value value,
                @Nullable ActionLink action
        ) implements Node {}

        record Section(
                String title,
                List<Node> children
        ) implements Node {
            public Section {
                children = List.copyOf(children);
            }
        }

        record ItemList(
                String title,
                List<Item> items
        ) implements Node {
            public ItemList {
                items = List.copyOf(items);
            }
        }

        /** A single entry inside an {@link ItemList}, optionally carrying an {@link ActionLink} and nested children. */
        record Item(
                Value value,
                @Nullable ActionLink action,
                List<Node> children
        ) {
            public Item {
                children = List.copyOf(children);
            }
        }

        /** Child {@link DebugDocument} embedded inside a bundle or error report at +1 indentation. */
        record Embedded(DebugDocument document) implements Node {}
    }
}
