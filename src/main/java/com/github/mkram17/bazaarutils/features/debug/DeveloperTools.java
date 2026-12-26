package com.github.mkram17.bazaarutils.features.debug;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.fabricmc.loader.api.FabricLoader;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * SkyBlockAPI {@link DevUtils} host for Bazaar Utils.
 * Subsystems declare their own entries via the static factory methods below and annotate them
 * with {@link DeveloperTool} so {@link #registerAll(List)} initializes them during {@link InitPhase#PRE_INIT}.
 */
public final class DeveloperTools extends DevUtils {
    public static final boolean IS_DEV = detectDevEnvironment();
    // Raw SLF4J logger avoids a <clinit> cycle with DefaultBazaarUtilsLogger's dev entry.
    private static final Logger LOG = LoggerFactory.getLogger("BazaarUtils");

    private static final Path PATH = resolvePath();

    public static final DeveloperTools INSTANCE = new DeveloperTools();

    private DeveloperTools() {
        super();

        try {
            loadFromProperties(PATH);
        } catch (Exception e) {
            LOG.warn("Failed to load dev properties from {}", PATH, e);
        }
    }

    /** Collects every {@link DeveloperTool}-annotated {@link DebugEntry} via parameter DI without retaining the list. */
    @BazaarUtilsBinding(phase = InitPhase.PRE_INIT, priority = Priority.LAST)
    public static @NotNull OnModuleInit registerAll(@NotNull List<DebugEntry> entries) {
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
        List<Long> boxedPresets = java.util.Arrays.stream(presets).boxed().toList();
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

    public static @NotNull List<String> activeOverrides() {
        List<String> active = new ArrayList<>();

        for (DebugEntry entry : INSTANCE.getDebugEntries().values()) {
            switch (entry) {
                case DebugToggle toggle -> {
                    if (toggle.get()) {
                        active.add(toggle.getLocation().getPath() + "=true");
                    }
                }
                case DebugSelect<?> select -> {
                    if (!select.isDefaultState()) {
                        active.add(select.getLocation().getPath() + "=" + Objects.requireNonNullElse(select.stateName(), "null"));
                    }
                }
                case DebugMultiSelect<?> multiSelect -> {
                    if (!multiSelect.isDefaultState()) {
                        active.add(multiSelect.getLocation().getPath() + "=[" + multiSelect.serialized() + "]");
                    }
                }

                default -> {}
            }
        }

        Collections.sort(active);

        return List.copyOf(active);
    }

    private static boolean detectDevEnvironment() {
        try {
            return FabricLoader.getInstance().isDevelopmentEnvironment();
        } catch (IllegalStateException | NullPointerException | LinkageError ignored) {
            return false;
        }
    }

    private static @NotNull Path resolvePath() {
        String specifiedPath = System.getProperty("bazaarutils.property_path");
        if (specifiedPath != null && !specifiedPath.isBlank()) {
            return Path.of(specifiedPath);
        }

        try {
            return FabricLoader.getInstance().getConfigDir().resolve("bazaarutils-dev.properties");
        } catch (IllegalStateException | NullPointerException | LinkageError exception) {
            return Path.of(System.getProperty("java.io.tmpdir", "/tmp"), "bazaarutils-dev.properties");
        }
    }

    private static @NotNull Identifier id(@NotNull String path) {
        return Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, path);
    }
}
