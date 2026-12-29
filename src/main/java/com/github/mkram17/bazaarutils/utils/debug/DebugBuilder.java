package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument.ActionLink;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument.Node;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Imperative builder constructing an immutable {@link DebugDocument} without eager
 * Minecraft {@link Component} allocations.
 */
public final class DebugBuilder {
    private @NotNull String title;
    private final @NotNull List<Node> nodes = new ArrayList<>();

    public DebugBuilder(@NotNull String title) {
        this.title = title;
    }

    public static @NotNull DebugDocument build(
            @NotNull String title,
            @NotNull Debuggable writer
    ) {
        DebugBuilder builder = new DebugBuilder(title);
        writer.writeDebug(builder);
        return builder.toDocument();
    }

    // ── Document Building ─────────────────────────────────────────────────────

    public @NotNull String title() {
        return title;
    }

    public @NotNull DebugBuilder title(@NotNull String title) {
        this.title = title;
        return this;
    }

    public @NotNull DebugBuilder subtitle(@NotNull String subtitle) {
        if (!subtitle.isBlank()) {
            this.title = this.title + " " + subtitle;
        }
        return this;
    }

    public @NotNull DebugBuilder field(@NotNull String name, @Nullable Object value) {
        return field(name, value, "", null);
    }

    public @NotNull DebugBuilder field(@NotNull String name, @Nullable Object value, @NotNull String suffix) {
        return field(name, value, suffix, null);
    }

    public @NotNull DebugBuilder field(@NotNull String name, @Nullable Object value, @Nullable ActionLink action) {
        return field(name, value, "", action);
    }

    public @NotNull DebugBuilder field(
            @NotNull String name,
            @Nullable Object value,
            @NotNull String suffix,
            @Nullable ActionLink action
    ) {
        nodes.add(new Node.Field(name, normalizeValue(value, suffix), action));
        return this;
    }

    public @NotNull DebugBuilder fieldIfPresent(@NotNull String name, @Nullable Object value) {
        if (value == null) return this;
        if (value instanceof Optional<?> opt && opt.isEmpty()) return this;
        return field(name, value);
    }

    public <T> @NotNull DebugBuilder fieldIfPresent(
            @NotNull String name,
            @NotNull Optional<T> value,
            @NotNull Function<? super T, ?> mapper
    ) {
        value.ifPresent(present -> field(name, mapper.apply(present)));
        return this;
    }

    /** Fault-isolated diagnostic field inspired by Minecraft's {@code CrashReportCategory.setDetail}. */
    public @NotNull DebugBuilder detail(@NotNull String name, @NotNull Supplier<?> supplier) {
        Object value;
        try {
            value = supplier.get();
        } catch (Exception exception) {
            value = "<error: " + Describable.formatThrowable(exception) + ">";
        }
        return field(name, value);
    }

    /** Formats {@code epochMs <= 0} as {@code "never"}, otherwise as a timestamp with relative age. */
    public @NotNull DebugBuilder timestamp(@NotNull String name, long epochMs) {
        return field(name, epochMs <= 0L ? "never" : TimeUtil.formatTimestampWithAge(epochMs));
    }

    public @NotNull DebugBuilder embed(@Nullable Debuggable target) {
        if (target != null) {
            target.writeDebug(this);
        }
        return this;
    }

    public @NotNull DebugBuilder section(@NotNull String sectionTitle, @NotNull Debuggable body) {
        DebugBuilder nested = new DebugBuilder(sectionTitle);
        body.writeDebug(nested);
        nodes.add(new Node.Section(sectionTitle, nested.nodes));
        return this;
    }

    public @NotNull DebugBuilder sectionIfPresent(@NotNull String sectionTitle, @Nullable Debuggable target) {
        return target == null ? this : section(sectionTitle, target);
    }

    public <T> @NotNull DebugBuilder sectionIfPresent(
            @NotNull String sectionTitle,
            @NotNull Optional<T> value,
            @NotNull BiConsumer<DebugBuilder, ? super T> body
    ) {
        value.ifPresent(present -> section(sectionTitle, nested -> body.accept(nested, present)));
        return this;
    }

    public <T> @NotNull DebugBuilder list(@NotNull String listTitle, @NotNull Collection<T> elements) {
        return list(listTitle, "none", elements);
    }

    public <T> @NotNull DebugBuilder list(
            @NotNull String listTitle,
            @NotNull String emptyPlaceholder,
            @NotNull Collection<T> elements
    ) {
        return list(listTitle, emptyPlaceholder, list -> {
            for (T element : elements) {
                if (element instanceof Debuggable.Item item) {
                    list.item(item);
                } else {
                    list.item(element);
                }
            }
        });
    }

    public <T> @NotNull DebugBuilder listIfNonEmpty(
            @NotNull String listTitle,
            @NotNull Collection<T> elements
    ) {
        return elements.isEmpty() ? this : list(listTitle, elements);
    }

    public <T> @NotNull DebugBuilder listIfNonEmpty(
            @NotNull String listTitle,
            @NotNull Collection<T> elements,
            @NotNull BiConsumer<ListBuilder, T> itemWriter
    ) {
        return elements.isEmpty() ? this : list(listTitle, elements, itemWriter);
    }

    public <T> @NotNull DebugBuilder list(
            @NotNull String listTitle,
            @NotNull Collection<T> elements,
            @NotNull BiConsumer<ListBuilder, T> itemWriter
    ) {
        return list(listTitle, "none", list -> {
            for (T element : elements) {
                itemWriter.accept(list, element);
            }
        });
    }

    public @NotNull DebugBuilder list(
            @NotNull String listTitle,
            @NotNull String emptyPlaceholder,
            @NotNull Consumer<ListBuilder> body
    ) {
        ListBuilder listBuilder = new ListBuilder();
        body.accept(listBuilder);

        List<Node.Item> items = listBuilder.items.isEmpty()
                ? List.of(new Node.Item(Node.Value.placeholder(emptyPlaceholder), null, List.of()))
                : listBuilder.items;

        nodes.add(new Node.ItemList(listTitle, items));
        return this;
    }

    public @NotNull DebugBuilder items(
            @NotNull String emptyPlaceholder,
            @NotNull Consumer<ListBuilder> body
    ) {
        return list("", emptyPlaceholder, body);
    }

    public <T> @NotNull DebugBuilder items(@NotNull Collection<T> elements) {
        return list("", "none", elements);
    }

    public <T> @NotNull DebugBuilder items(
            @NotNull String emptyPlaceholder,
            @NotNull Collection<T> elements
    ) {
        return list("", emptyPlaceholder, elements);
    }

    public @NotNull DebugBuilder embed(@NotNull DebugDocument document) {
        nodes.add(new Node.Embedded(document));
        return this;
    }

    public @NotNull DebugDocument toDocument() {
        return new DebugDocument(title, nodes);
    }

    // ── Value Normalization ───────────────────────────────────────────────────

    static @NotNull Node.Value normalizeValue(@Nullable Object raw, @NotNull String suffix) {
        Object value = raw instanceof Optional<?> optional ? optional.orElse(null) : raw;

        return switch (value) {
            case null -> new Node.Value(
                    Node.ValueKind.NULL,
                    raw instanceof Optional<?> ? "none" : "null",
                    null,
                    suffix);

            case Boolean flag -> new Node.Value(
                    flag ? Node.ValueKind.BOOLEAN_TRUE : Node.ValueKind.BOOLEAN_FALSE,
                    Boolean.toString(flag),
                    null,
                    suffix);

            case Number number -> new Node.Value(
                    Node.ValueKind.NUMBER,
                    formatNumber(number),
                    null,
                    suffix);

            case Describable describable -> new Node.Value(
                    Node.ValueKind.DESCRIBABLE,
                    describable.describe(),
                    null,
                    suffix);

            case Path path -> new Node.Value(
                    Node.ValueKind.DESCRIBABLE,
                    FabricEnvironment.sanitizePath(path),
                    null,
                    suffix);

            case Throwable throwable -> new Node.Value(
                    Node.ValueKind.OTHER,
                    Describable.formatThrowable(throwable),
                    null,
                    suffix);

            case StringRepresentable representable -> new Node.Value(
                    Node.ValueKind.ENUM,
                    representable.getSerializedName(),
                    null,
                    suffix);

            case Enum<?> enumValue -> new Node.Value(
                    Node.ValueKind.ENUM,
                    enumValue.name(),
                    null,
                    suffix);

            case Instant instant -> new Node.Value(
                    Node.ValueKind.INSTANT,
                    TimeUtil.formatLocalTime(instant.toEpochMilli()),
                    null,
                    suffix);

            case Component component -> new Node.Value(
                    Node.ValueKind.COMPONENT,
                    Util.stripFormatCodes(component.getString()),
                    component,
                    suffix);

            case String text -> new Node.Value(
                    Node.ValueKind.STRING,
                    text,
                    null,
                    suffix);

            default -> new Node.Value(
                    Node.ValueKind.OTHER,
                    value.toString(),
                    null,
                    suffix);
        };
    }

    private static @NotNull String formatNumber(@NotNull Number number) {
        return switch (number) {
            case BigDecimal decimal -> decimal.stripTrailingZeros().toPlainString();
            case BigInteger integer -> integer.toString();
            case Double ignored -> formatFloating(number.doubleValue());
            case Float ignored -> formatFloating(number.doubleValue());
            default -> Long.toString(number.longValue());
        };
    }

    private static @NotNull String formatFloating(double value) {
        if (!Double.isFinite(value)) return Double.toString(value);
        return BigDecimal.valueOf(value == 0.0 ? 0.0 : value).stripTrailingZeros().toPlainString();
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    public static final class ListBuilder {
        private final @NotNull List<Node.Item> items = new ArrayList<>();

        public @NotNull ListBuilder item(@NotNull Debuggable.Item entry) {
            return item(entry.debugHeader(), entry.debugHeaderSuffix(), entry.debugAction(), entry::writeDebug);
        }

        public @NotNull ListBuilder item(@Nullable Object value) {
            return item(value, (ActionLink) null);
        }

        public @NotNull ListBuilder item(@Nullable Object value, @Nullable ActionLink action) {
            return item(value, "", action);
        }

        public @NotNull ListBuilder item(@Nullable Object value, @NotNull String suffix, @Nullable ActionLink action) {
            items.add(new Node.Item(normalizeValue(value, suffix), action, List.of()));
            return this;
        }

        public @NotNull ListBuilder item(@Nullable Object value, @NotNull Debuggable children) {
            return item(value, "", null, children);
        }

        public @NotNull ListBuilder item(
                @Nullable Object value,
                @Nullable ActionLink action,
                @NotNull Debuggable children
        ) {
            return item(value, "", action, children);
        }

        public @NotNull ListBuilder item(
                @Nullable Object value,
                @NotNull String suffix,
                @Nullable ActionLink action,
                @NotNull Debuggable children
        ) {
            DebugBuilder nested = new DebugBuilder("");
            children.writeDebug(nested);
            items.add(new Node.Item(normalizeValue(value, suffix), action, nested.nodes));
            return this;
        }
    }
}
