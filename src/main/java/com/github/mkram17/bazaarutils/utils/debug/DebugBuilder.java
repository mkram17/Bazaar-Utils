package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;

import net.minecraft.network.chat.Component;
import net.minecraft.util.StringRepresentable;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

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
@NullMarked
public final class DebugBuilder {
    private final List<DebugDocument.Node> nodes = new ArrayList<>();
    private String title;

    DebugBuilder(String title) {
        this.title = title;
    }

    public static DebugDocument build(
            String title,
            Debuggable writer
    ) {
        DebugBuilder builder = new DebugBuilder(title);

        writer.writeDebug(builder);

        return builder.toDocument();
    }

    // ── Document Building ─────────────────────────────────────────────────────

    public String title() {
        return title;
    }

    public DebugBuilder title(String title) {
        this.title = title;

        return this;
    }

    public DebugBuilder subtitle(String subtitle) {
        if (!subtitle.isBlank()) {
            this.title = this.title + " " + subtitle;
        }

        return this;
    }

    public DebugBuilder field(String name, @Nullable Object value) {
        return field(name, value, "", null);
    }

    public DebugBuilder field(String name, @Nullable Object value, String suffix) {
        return field(name, value, suffix, null);
    }

    public DebugBuilder field(String name, @Nullable Object value, DebugDocument.@Nullable ActionLink action) {
        return field(name, value, "", action);
    }

    public DebugBuilder field(
            String name,
            @Nullable Object value,
            String suffix,
            DebugDocument.@Nullable ActionLink action
    ) {
        nodes.add(new DebugDocument.Node.Field(name, normalizeValue(value, suffix), action));

        return this;
    }

    public DebugBuilder fieldIfPresent(String name, @Nullable Object value) {
        if (value == null) return this;
        if (value instanceof Optional<?> opt && opt.isEmpty()) return this;

        return field(name, value);
    }

    public <T> DebugBuilder fieldIfPresent(
            String name,
            Optional<T> value,
            Function<? super T, ?> mapper
    ) {
        value.ifPresent(present -> field(name, mapper.apply(present)));

        return this;
    }

    /** Fault-isolated diagnostic field inspired by Minecraft's {@code CrashReportCategory.setDetail}. */
    public DebugBuilder detail(String name, Supplier<?> supplier) {
        Object value;

        try {
            value = supplier.get();
        } catch (Exception exception) {
            value = "<error: " + Describable.formatThrowable(exception) + ">";
        }

        return field(name, value);
    }

    /** Formats {@code epochMs <= 0} as {@code "never"}, otherwise as a timestamp with relative age. */
    public DebugBuilder timestamp(String name, long epochMs) {
        return field(name, epochMs <= 0L ? "never" : TimeUtil.formatTimestampWithAge(epochMs));
    }

    public DebugBuilder embed(@Nullable Debuggable target) {
        if (target != null) {
            target.writeDebug(this);
        }

        return this;
    }

    public DebugBuilder embed(DebugDocument document) {
        nodes.add(new DebugDocument.Node.Embedded(document));

        return this;
    }

    public DebugBuilder section(String sectionTitle, Debuggable body) {
        DebugBuilder nested = new DebugBuilder(sectionTitle);

        body.writeDebug(nested);
        nodes.add(new DebugDocument.Node.Section(sectionTitle, nested.nodes));

        return this;
    }

    public DebugBuilder sectionIfPresent(String sectionTitle, @Nullable Debuggable target) {
        return target == null ? this : section(sectionTitle, target);
    }

    public <T> DebugBuilder sectionIfPresent(
            String sectionTitle,
            Optional<T> value,
            BiConsumer<DebugBuilder, ? super T> body
    ) {
        value.ifPresent(present -> section(sectionTitle, nested -> body.accept(nested, present)));

        return this;
    }

    public <T> DebugBuilder list(String listTitle, Collection<T> elements) {
        return list(listTitle, "none", elements);
    }

    public <T> DebugBuilder list(
            String listTitle,
            String emptyPlaceholder,
            Collection<T> elements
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

    public <T> DebugBuilder list(
            String listTitle,
            Collection<T> elements,
            BiConsumer<ListBuilder, T> itemWriter
    ) {
        return list(listTitle, "none", list -> {
            for (T element : elements) {
                itemWriter.accept(list, element);
            }
        });
    }

    public DebugBuilder list(
            String listTitle,
            String emptyPlaceholder,
            Consumer<ListBuilder> body
    ) {
        ListBuilder listBuilder = new ListBuilder();
        body.accept(listBuilder);

        List<DebugDocument.Node.Item> items = listBuilder.items.isEmpty()
                ? List.of(new DebugDocument.Node.Item(DebugDocument.Node.Value.placeholder(emptyPlaceholder), null, List.of()))
                : listBuilder.items;

        nodes.add(new DebugDocument.Node.ItemList(listTitle, items));

        return this;
    }

    public <T> DebugBuilder listIfNonEmpty(
            String listTitle,
            Collection<T> elements
    ) {
        return elements.isEmpty() ? this : list(listTitle, elements);
    }

    public <T> DebugBuilder listIfNonEmpty(
            String listTitle,
            Collection<T> elements,
            BiConsumer<ListBuilder, T> itemWriter
    ) {
        return elements.isEmpty() ? this : list(listTitle, elements, itemWriter);
    }

    public <T> DebugBuilder items(Collection<T> elements) {
        return list("", "none", elements);
    }

    public DebugBuilder items(
            String emptyPlaceholder,
            Consumer<ListBuilder> body
    ) {
        return list("", emptyPlaceholder, body);
    }

    public <T> DebugBuilder items(
            String emptyPlaceholder,
            Collection<T> elements
    ) {
        return list("", emptyPlaceholder, elements);
    }


    DebugDocument toDocument() {
        return new DebugDocument(title, nodes);
    }

    // ── Value Normalization ───────────────────────────────────────────────────

    private static DebugDocument.Node.Value normalizeValue(@Nullable Object raw, String suffix) {
        Object value = raw instanceof Optional<?> optional ? optional.orElse(null) : raw;

        return switch (value) {
            case null -> new DebugDocument.Node.Value(
                    DebugDocument.Node.ValueKind.NULL,
                    raw instanceof Optional<?> ? "none" : "null",
                    null,
                    suffix);

            case Boolean flag -> new DebugDocument.Node.Value(
                    flag ? DebugDocument.Node.ValueKind.BOOLEAN_TRUE : DebugDocument.Node.ValueKind.BOOLEAN_FALSE,
                    Boolean.toString(flag),
                    null,
                    suffix);

            case Number number -> new DebugDocument.Node.Value(
                    DebugDocument.Node.ValueKind.NUMBER,
                    formatNumber(number),
                    null,
                    suffix);

            case Describable describable -> new DebugDocument.Node.Value(
                    DebugDocument.Node.ValueKind.DESCRIBABLE,
                    describable.describe(),
                    null,
                    suffix);

            case Path path -> new DebugDocument.Node.Value(
                    DebugDocument.Node.ValueKind.DESCRIBABLE,
                    FabricEnvironment.sanitizePath(path),
                    null,
                    suffix);

            case Throwable throwable -> new DebugDocument.Node.Value(
                    DebugDocument.Node.ValueKind.OTHER,
                    Describable.formatThrowable(throwable),
                    null,
                    suffix);

            case StringRepresentable representable -> new DebugDocument.Node.Value(
                    DebugDocument.Node.ValueKind.ENUM,
                    representable.getSerializedName(),
                    null,
                    suffix);

            case Enum<?> enumValue -> new DebugDocument.Node.Value(
                    DebugDocument.Node.ValueKind.ENUM,
                    enumValue.name(),
                    null,
                    suffix);

            case Instant instant -> new DebugDocument.Node.Value(
                    DebugDocument.Node.ValueKind.INSTANT,
                    TimeUtil.formatLocalTime(instant.toEpochMilli()),
                    null,
                    suffix);

            case Component component -> new DebugDocument.Node.Value(
                    DebugDocument.Node.ValueKind.COMPONENT,
                    Util.stripFormatCodes(component.getString()),
                    component,
                    suffix);

            case String text -> new DebugDocument.Node.Value(
                    DebugDocument.Node.ValueKind.STRING,
                    text,
                    null,
                    suffix);

            default -> new DebugDocument.Node.Value(
                    DebugDocument.Node.ValueKind.OTHER,
                    value.toString(),
                    null,
                    suffix);
        };
    }

    private static String formatNumber(Number number) {
        return switch (number) {
            case BigDecimal decimal -> decimal.stripTrailingZeros().toPlainString();
            case BigInteger integer -> integer.toString();
            case Double ignored -> formatFloating(number.doubleValue());
            case Float ignored -> formatFloating(number.doubleValue());
            default -> Long.toString(number.longValue());
        };
    }

    private static String formatFloating(double value) {
        if (!Double.isFinite(value)) return Double.toString(value);

        return BigDecimal.valueOf(value == 0.0 ? 0.0 : value).stripTrailingZeros().toPlainString();
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    public static final class ListBuilder {
        private final List<DebugDocument.Node.Item> items = new ArrayList<>();

        ListBuilder() {}

        public ListBuilder item(Debuggable.Item entry) {
            return item(entry.debugHeader(), entry.debugHeaderSuffix(), entry.debugAction(), entry::writeDebug);
        }

        public ListBuilder item(@Nullable Object value) {
            return item(value, (DebugDocument.ActionLink) null);
        }

        public ListBuilder item(@Nullable Object value, DebugDocument.@Nullable ActionLink action) {
            return item(value, "", action);
        }

        public ListBuilder item(@Nullable Object value, Debuggable children) {
            return item(value, "", null, children);
        }

        public ListBuilder item(@Nullable Object value, String suffix, DebugDocument.@Nullable ActionLink action) {
            items.add(new DebugDocument.Node.Item(normalizeValue(value, suffix), action, List.of()));

            return this;
        }

        public ListBuilder item(
                @Nullable Object value,
                DebugDocument.@Nullable ActionLink action,
                Debuggable children
        ) {
            return item(value, "", action, children);
        }

        public ListBuilder item(
                @Nullable Object value,
                String suffix,
                DebugDocument.@Nullable ActionLink action,
                Debuggable children
        ) {
            DebugBuilder nested = new DebugBuilder("");

            children.writeDebug(nested);
            items.add(new DebugDocument.Node.Item(normalizeValue(value, suffix), action, nested.nodes));

            return this;
        }
    }
}
