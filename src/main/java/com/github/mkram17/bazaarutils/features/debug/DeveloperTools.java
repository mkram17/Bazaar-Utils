package com.github.mkram17.bazaarutils.features.debug;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tech.thatgravyboat.skyblockapi.utils.devutils.DevUtils;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugEntry;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugMultiSelect;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * SkyBlockAPI {@link DevUtils} host for Bazaar Utils.
 * Subsystems declare their own entries via the static factory methods below using
 * {@code <group>/<leaf>} paths and annotate them with {@link DeveloperTool} so
 * {@link #registerAll(List)} validates uniqueness and initializes them during
 * {@link InitPhase#PRE_INIT}.
 */
public final class DeveloperTools extends DevUtils {
    public static final boolean IS_DEV = FabricEnvironment.isDevelopmentEnvironment();
    // Raw SLF4J logger avoids a <clinit> cycle with DefaultBazaarUtilsLogger's dev entry.
    private static final @NotNull Logger LOG = LoggerFactory.getLogger("BazaarUtils");

    private static final @NotNull Path PATH = resolvePath();

    public static final @NotNull DeveloperTools INSTANCE = new DeveloperTools();

    private DeveloperTools() {
        super();

        try {
            loadFromProperties(PATH);
        } catch (Exception e) {
            LOG.warn("Failed to load dev properties from {}", PATH, e);
        }
    }

    /** Collects every {@link DeveloperTool}-annotated {@link DebugEntry} via parameter DI and fails fast on duplicates. */
    @BazaarUtilsBinding(phase = InitPhase.PRE_INIT, priority = Priority.LAST)
    public static @NotNull OnModuleInit registerAll(@NotNull List<DebugEntry> entries) {
        Set<Identifier> seen = new HashSet<>(entries.size());
        for (DebugEntry entry : entries) {
            Identifier location = entry.getLocation();
            if (!seen.add(location)) {
                throw new IllegalStateException("Duplicate @DeveloperTool entry registered for " + location);
            }
        }
        int count = entries.size();

        return () -> LOG.info("DeveloperTools initialized — {} entries registered", count);
    }

    @Override
    public @NotNull String getNamespace() {
        return BazaarUtils.MOD_ID;
    }

    @Override
    public @NotNull String getCommandName() {
        return "bu developer";
    }

    @Override
    public boolean getSupportsChangingDefault() {
        return true;
    }

    @Override
    protected @NotNull Path getPath() {
        return PATH;
    }

    @Override
    public void send(@NotNull MutableComponent component) {
        PlayerChat.info(component);
    }

    @Override
    public @NotNull String toString() {
        return "BazaarUtils";
    }

    public static @NotNull DebugToggle toggle(
            @NotNull String path,
            @NotNull String description
    ) {
        return new DebugToggle(id(path), description, INSTANCE);
    }

    public static <T extends Enum<T>> @NotNull DebugSelect<T> select(
            @NotNull String path,
            @NotNull String description,
            @NotNull T defaultValue
    ) {
        Class<T> enumClass = defaultValue.getDeclaringClass();
        return new DebugSelect<>(id(path), description, INSTANCE, defaultValue, Enum::name, List.of(enumClass.getEnumConstants()));
    }

    public static <T> @NotNull DebugSelect<T> select(
            @NotNull String path,
            @NotNull String description,
            @NotNull T defaultValue,
            @NotNull List<T> presets,
            @NotNull Function<T, String> formatter
    ) {
        return new DebugSelect<>(id(path), description, INSTANCE, defaultValue, formatter::apply, presets);
    }

    public static <T extends Enum<T>> @NotNull DebugSelect<T> nullableSelect(
            @NotNull String path,
            @NotNull String description,
            @NotNull Class<T> enumClass
    ) {
        return new DebugSelect<>(id(path), description, INSTANCE, null, Enum::name, List.of(enumClass.getEnumConstants()));
    }

    public static <T> @NotNull DebugSelect<T> nullableSelect(
            @NotNull String path,
            @NotNull String description,
            @NotNull List<T> presets,
            @NotNull Function<T, String> formatter
    ) {
        return new DebugSelect<>(id(path), description, INSTANCE, null, formatter::apply, presets);
    }

    public static @NotNull DebugSelect<Boolean> nullableBoolean(
            @NotNull String path,
            @NotNull String description
    ) {
        return nullableSelect(path, description, List.of(true, false), String::valueOf);
    }

    public static @NotNull DebugSelect<Long> durationMs(
            @NotNull String path,
            @NotNull String description,
            long defaultMs,
            long... presets
    ) {
        List<Long> boxedPresets = Arrays.stream(presets).boxed().toList();
        return select(path, description, defaultMs, boxedPresets, millis -> millis + "ms");
    }

    public static <T extends Enum<T>> @NotNull DebugMultiSelect<T> multiSelect(
            @NotNull String path,
            @NotNull String description,
            @NotNull T[] values
    ) {
        List<T> allValues = List.of(values);
        return new DebugMultiSelect<>(id(path), description, INSTANCE, Set.of(), Enum::name, () -> allValues);
    }

    /** Sorted stream of inspected developer entries for composing active-override filters and views. */
    public static @NotNull Stream<EntryState> overrides() {
        return INSTANCE.getDebugEntries().values().stream()
                .map(EntryState::inspect)
                .flatMap(Optional::stream)
                .sorted();
    }

    private static @NotNull Path resolvePath() {
        String specifiedPath = System.getProperty("bazaarutils.property_path");
        if (specifiedPath != null && !specifiedPath.isBlank()) {
            return Path.of(specifiedPath);
        }

        return FabricEnvironment.getConfigDirOrTemp().resolve("bazaarutils-dev.properties");
    }

    private static @NotNull Identifier id(@NotNull String path) {
        return DiagnosticKey.validateNamespacedPath(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, path));
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    /** Immutable state snapshot over a {@link DebugEntry} shared by diagnostics and command tooltips. */
    public record EntryState(
            @NotNull Identifier id,
            @NotNull DebugEntry entry,
            @NotNull String formattedValue,
            @NotNull String statusTag,
            boolean active
    ) implements Describable, Comparable<EntryState> {
        public @NotNull String path() {
            return id.getPath();
        }

        public boolean isActive() {
            return active;
        }

        @Override
        public @NotNull String describe() {
            return path() + "=" + formattedValue;
        }

        public @NotNull String tooltip() {
            if (!entry.hasDescription()) return statusTag;
            return statusTag.isEmpty() ? entry.getDescription() : statusTag + " " + entry.getDescription();
        }

        @Override
        public int compareTo(@NotNull EntryState other) {
            return id.toString().compareTo(other.id.toString());
        }

        public static @NotNull Optional<EntryState> inspect(@NotNull DebugEntry entry) {
            return switch (entry) {
                case DebugToggle toggle -> Optional.of(new EntryState(
                        toggle.getLocation(),
                        toggle,
                        String.valueOf(toggle.get()),
                        toggle.get() ? "[ON]" : "[OFF]",
                        toggle.get()));
                case DebugSelect<?> select -> {
                    String value = Objects.requireNonNullElse(select.stateName(), "null");
                    yield Optional.of(new EntryState(
                            select.getLocation(),
                            select,
                            value,
                            "[current: " + value + "]",
                            !select.isDefaultState()));
                }
                case DebugMultiSelect<?> multi -> {
                    String serialized = multi.serialized();
                    yield Optional.of(new EntryState(
                            multi.getLocation(),
                            multi,
                            "[" + serialized + "]",
                            "[active: " + (serialized.isEmpty() ? "none" : serialized) + "]",
                            !multi.isDefaultState()));
                }
                default -> Optional.empty();
            };
        }
    }
}
