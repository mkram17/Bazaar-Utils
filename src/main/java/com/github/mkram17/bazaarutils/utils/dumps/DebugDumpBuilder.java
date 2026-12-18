package com.github.mkram17.bazaarutils.utils.dumps;

import com.github.mkram17.bazaarutils.data.stored.SessionDumpStorage;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Fluent Catppuccin Mocha debug-dump builder producing clickable chat messages
 * and fenced Discord Markdown clipboard exports.
 */
public final class DebugDumpBuilder {
    public static final int GREEN = 0xa6e3a1;
    public static final int BLUE = 0x89b4fa;
    public static final int LAVENDER = 0xb4befe;
    public static final int RED = 0xf38ba8;
    public static final int PEACH = 0xfab387;
    public static final int YELLOW = 0xf9e2af;
    public static final int TEAL = 0x94e2d5;
    public static final int MAUVE = 0xcba6f7;
    public static final int TEXT = 0xcdd6f4;
    public static final int SUBTEXT0 = 0xa6adc8;
    public static final int OVERLAY0 = 0x6c7086;

    private static final int[] DEPTH_COLORS = {BLUE, MAUVE, TEAL, GREEN, PEACH, YELLOW};

    private DebugDumpBuilder() {}

    public static @NotNull RootDump root(@NotNull String displayName) {
        return new RootDump(displayName);
    }

    public static @NotNull RootDump bundle(@NotNull String displayName, @NotNull List<RootDump> dumps) {
        RootDump combined = new RootDump(displayName);

        for (RootDump dump : dumps) {
            combined.appendDump(dump);
        }

        return combined;
    }

    private record EntryLine(int indentDepth, Component chatComponent, String plainText) {}

    public static sealed class DumpSection permits RootDump {
        protected final int depth;
        protected final List<EntryLine> lines;

        protected DumpSection(int depth, List<EntryLine> lines) {
            this.depth = depth;
            this.lines = lines;
        }

        public @NotNull DumpSection field(@NotNull String name, @Nullable Object value) {
            return field(name, value, "");
        }

        public @NotNull DumpSection field(@NotNull String name, @Nullable Object value, @NotNull String suffix) {
            FormattedValue formatted = formatValue(value, suffix);
            String plain = name + ": " + formatted.plain();

            MutableComponent comp = Component.literal(name + ": ").withStyle(colorStyle(SUBTEXT0))
                    .append(formatted.component())
                    .withStyle(copyStyle(plain, "Click to copy line"));

            lines.add(new EntryLine(depth, comp, plain));

            return this;
        }

        public @NotNull DumpSection section(@NotNull String title, @NotNull Consumer<DumpSection> consumer) {
            String headerPlain = title + ":";

            MutableComponent header = Component.literal(headerPlain)
                    .withStyle(colorStyle(LAVENDER))
                    .withStyle(copyStyle(headerPlain, "Click to copy"));

            lines.add(new EntryLine(depth, header, headerPlain));

            consumer.accept(new DumpSection(depth + 1, lines));

            return this;
        }

        public @NotNull DumpSection list(@NotNull String title, @NotNull Consumer<ListSection> consumer) {
            String headerPlain = title + ":";

            MutableComponent header = Component.literal(headerPlain)
                    .withStyle(colorStyle(LAVENDER))
                    .withStyle(copyStyle(headerPlain, "Click to copy"));

            lines.add(new EntryLine(depth, header, headerPlain));

            consumer.accept(new ListSection(depth + 1, lines));

            return this;
        }
    }

    public static final class ListSection {
        private final int depth;
        private final List<EntryLine> lines;

        private ListSection(int depth, List<EntryLine> lines) {
            this.depth = depth;
            this.lines = lines;
        }

        public @NotNull ListSection item(@Nullable Object value) {
            FormattedValue formatted = formatValue(value, "");
            String plain = "- " + formatted.plain();

            MutableComponent comp = bulletComponent(depth)
                    .append(formatted.component())
                    .withStyle(copyStyle(plain, "Click to copy line"));

            lines.add(new EntryLine(depth, comp, plain));

            return this;
        }

        public @NotNull ListSection item(@Nullable Object value, @NotNull Consumer<DumpSection> nested) {
            item(value);

            nested.accept(new DumpSection(depth + 1, lines));

            return this;
        }

        public @NotNull ListSection literal(@NotNull Component component, @NotNull String copyLine) {
            MutableComponent line = bulletComponent(depth).append(component);
            String bulletPlain = "- " + copyLine;

            if (component.getStyle().getClickEvent() == null) {
                line.withStyle(copyStyle(bulletPlain, "Click to copy line"));
            }

            lines.add(new EntryLine(depth, line, bulletPlain));

            return this;
        }

        public @NotNull ListSection section(@NotNull String title, @NotNull Consumer<DumpSection> consumer) {
            String headerPlain = "- " + title + ":";

            MutableComponent header = bulletComponent(depth)
                    .append(Component.literal(title + ":").withStyle(colorStyle(LAVENDER)))
                    .withStyle(copyStyle(headerPlain, "Click to copy"));

            lines.add(new EntryLine(depth, header, headerPlain));

            consumer.accept(new DumpSection(depth + 1, lines));

            return this;
        }

        public @NotNull ListSection list(@NotNull String title, @NotNull Consumer<ListSection> consumer) {
            String headerPlain = "- " + title + ":";

            MutableComponent header = bulletComponent(depth)
                    .append(Component.literal(title + ":").withStyle(colorStyle(LAVENDER)))
                    .withStyle(copyStyle(headerPlain, "Click to copy"));

            lines.add(new EntryLine(depth, header, headerPlain));

            consumer.accept(new ListSection(depth + 1, lines));

            return this;
        }
    }

    public static final class RootDump extends DumpSection {
        private final String displayName;
        @Nullable private String sourceKey;

        private RootDump(String displayName) {
            super(0, new ArrayList<>());
            this.displayName = displayName;
        }

        public @NotNull RootDump withSourceKey(@NotNull String sourceKey) {
            this.sourceKey = sourceKey;
            return this;
        }

        @Override
        public @NotNull RootDump field(@NotNull String name, @Nullable Object value) {
            super.field(name, value);
            return this;
        }

        @Override
        public @NotNull RootDump field(@NotNull String name, @Nullable Object value, @NotNull String suffix) {
            super.field(name, value, suffix);
            return this;
        }

        @Override
        public @NotNull RootDump section(@NotNull String title, @NotNull Consumer<DumpSection> consumer) {
            super.section(title, consumer);
            return this;
        }

        @Override
        public @NotNull RootDump list(@NotNull String title, @NotNull Consumer<ListSection> consumer) {
            super.list(title, consumer);
            return this;
        }

        public void appendDump(@NotNull RootDump child) {
            String headerPlain = child.displayName + ":";
            MutableComponent header = Component.literal(child.displayName)
                    .withStyle(colorStyle(GREEN));

            lines.add(new EntryLine(0, header, headerPlain));

            for (EntryLine entry : child.lines) {
                lines.add(new EntryLine(entry.indentDepth() + 1, entry.chatComponent(), entry.plainText()));
            }
        }

        public @NotNull String plainBody() {
            StringBuilder builder = new StringBuilder("# ").append(displayName);

            for (EntryLine line : lines) {
                builder.append('\n')
                        .append("  ".repeat(line.indentDepth()))
                        .append(line.plainText());
            }

            return builder.toString();
        }

        public @NotNull String copyValue() {
            return "```yaml\n" + plainBody().replace("```", "``\u200B`") + "\n```";
        }

        public @NotNull Component toBodyComponent(@NotNull String dumpId) {
            Style copyCommandStyle = runCommandStyle("/bu debug copy " + dumpId, "Click to copy dump " + dumpId);

            MutableComponent root = Component.literal(displayName)
                    .withStyle(colorStyle(GREEN));

            for (EntryLine line : lines) {
                root.append(Component.literal("\n" + "  ".repeat(line.indentDepth())));
                root.append(line.chatComponent());
            }

            root.append(Component.literal("\n"))
                    .append(Component.literal("[Copy full dump]")
                            .withStyle(colorStyle(BLUE).withUnderlined(true))
                            .withStyle(copyCommandStyle));

            return root;
        }

        public void send() {
            String key = sourceKey != null && !sourceKey.isBlank() ? sourceKey : displayName;
            var stored = SessionDumpStorage.storeDebug(key, displayName, copyValue());

            PlayerChat.info(toBodyComponent(stored.id()));
        }
    }

    private record FormattedValue(Component component, String plain) {}

    private static FormattedValue formatValue(@Nullable Object value, String suffix) {
        return switch (value) {
            case null -> new FormattedValue(
                    Component.literal("null" + suffix).withStyle(colorStyle(OVERLAY0)),
                    "null" + suffix);

            case Boolean flag -> {
                String text = flag + suffix;

                yield new FormattedValue(
                        Component.literal(text).withStyle(colorStyle(flag ? GREEN : RED)),
                        text);
            }

            case Number number -> {
                String text = formatNumber(number) + suffix;

                yield new FormattedValue(
                        Component.literal(text).withStyle(colorStyle(TEAL)),
                        text);
            }

            case Enum<?> enumValue -> {
                String text = enumValue.name() + suffix;

                yield new FormattedValue(
                        Component.literal(text).withStyle(colorStyle(PEACH)),
                        text);
            }

            case Instant instant -> {
                String text = TimeUtil.formatLocalTime(instant.toEpochMilli()) + suffix;

                yield new FormattedValue(
                        Component.literal(text).withStyle(colorStyle(YELLOW)),
                        text);
            }

            case Describable describable -> {
                String text = describable.describe() + suffix;

                yield new FormattedValue(
                        Component.literal(text).withStyle(colorStyle(LAVENDER)),
                        text);
            }

            case Component component -> {
                String plain = Util.stripFormatCodes(component.getString()) + suffix;

                yield new FormattedValue(
                        suffix.isEmpty() ? component : component.copy().append(Component.literal(suffix).withStyle(colorStyle(TEXT))),
                        plain);
            }

            default -> {
                String text = value + suffix;

                int color = value instanceof String ? GREEN : TEXT;

                yield new FormattedValue(
                        Component.literal(text).withStyle(colorStyle(color)),
                        text);
            }
        };
    }

    private static String formatNumber(Number number) {
        if (number instanceof BigDecimal decimal) {
            return decimal.stripTrailingZeros().toPlainString();
        }
        if (number instanceof Double || number instanceof Float) {
            double value = number.doubleValue();
            if (!Double.isFinite(value)) return Double.toString(value);

            return BigDecimal.valueOf(value == 0.0 ? 0.0 : value).stripTrailingZeros().toPlainString();
        }

        return Long.toString(number.longValue());
    }

    private static MutableComponent bulletComponent(int depth) {
        int color = DEPTH_COLORS[Math.floorMod(depth, DEPTH_COLORS.length)];

        return Component.literal("- ").withStyle(colorStyle(color));
    }

    public static Style colorStyle(int rgb) {
        return Style.EMPTY.withColor(rgb).withItalic(false);
    }

    private static Style copyStyle(String text, String hoverHint) {
        return Style.EMPTY
                .withClickEvent(new ClickEvent.CopyToClipboard(text))
                .withHoverEvent(new HoverEvent.ShowText(
                        Component.literal(hoverHint).withStyle(colorStyle(SUBTEXT0))));
    }

    private static Style runCommandStyle(String command, String hoverHint) {
        return Style.EMPTY
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(
                        Component.literal(hoverHint).withStyle(colorStyle(SUBTEXT0))));
    }
}
