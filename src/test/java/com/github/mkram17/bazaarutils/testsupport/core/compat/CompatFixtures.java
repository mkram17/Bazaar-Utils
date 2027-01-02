package com.github.mkram17.bazaarutils.testsupport.core.compat;

import com.github.mkram17.bazaarutils.core.compat.CompatEntry;
import com.github.mkram17.bazaarutils.core.compat.CompatFactory;
import com.github.mkram17.bazaarutils.core.compat.CompatRegistry;
import com.github.mkram17.bazaarutils.core.compat.CompatVersionPredicates;

import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.jetbrains.annotations.NotNull;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** Fluent test fixture for constructing isolated {@link CompatEntry} and {@link CompatRegistry} instances. */
public final class CompatFixtures {
    private static final Constructor<CompatRegistry> REGISTRY_CTOR = resolveRegistryConstructor();

    private CompatFixtures() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static <S> @NotNull EntryBuilder<S> entry(@NotNull Class<S> serviceType) {
        return new EntryBuilder<>(serviceType);
    }

    public static @NotNull Version version(@NotNull String raw) {
        try {
            return Version.parse(raw);
        } catch (VersionParsingException exception) {
            throw new AssertionError("Invalid test version: " + raw, exception);
        }
    }

    public static @NotNull CompatRegistry registry(
            @NotNull List<CompatEntry<?>> entries,
            @NotNull Map<String, Version> installedVersions
    ) {
        Function<String, Optional<Version>> lookup = modId -> Optional.ofNullable(installedVersions.get(modId));
        return registry(entries, lookup);
    }

    public static @NotNull CompatRegistry registry(
            @NotNull List<CompatEntry<?>> entries,
            @NotNull Function<String, Optional<Version>> versionLookup
    ) {
        try {
            return REGISTRY_CTOR.newInstance(entries, versionLookup);
        } catch (InstantiationException | IllegalAccessException exception) {
            throw new AssertionError("Failed to invoke CompatRegistry package-private constructor", exception);
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }

            if (cause instanceof Error error) {
                throw error;
            }

            throw new AssertionError("Unexpected failure constructing CompatRegistry", cause);
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static Constructor<CompatRegistry> resolveRegistryConstructor() {
        try {
            Constructor<CompatRegistry> ctor = CompatRegistry.class.getDeclaredConstructor(Iterable.class, Function.class);
            ctor.setAccessible(true);

            return ctor;
        } catch (NoSuchMethodException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public static final class EntryBuilder<S> {
        private final Class<S> serviceType;

        private String modId = "testmod";
        private String range = "*";
        private int priority = 0;
        private String implName = "TestCompat";

        private CompatFactory<S> factory = () -> {
            throw new AssertionError("Factory must be configured before activation");
        };

        private EntryBuilder(@NotNull Class<S> serviceType) {
            this.serviceType = serviceType;
        }

        public @NotNull EntryBuilder<S> modId(@NotNull String modId) {
            this.modId = modId;
            return this;
        }

        public @NotNull EntryBuilder<S> range(@NotNull String range) {
            this.range = range;
            return this;
        }

        public @NotNull EntryBuilder<S> priority(int priority) {
            this.priority = priority;
            return this;
        }

        public @NotNull EntryBuilder<S> implName(@NotNull String implName) {
            this.implName = implName;
            return this;
        }

        public @NotNull EntryBuilder<S> factory(@NotNull CompatFactory<S> factory) {
            this.factory = factory;
            return this;
        }

        public @NotNull EntryBuilder<S> returning(@NotNull S instance) {
            this.factory = () -> instance;
            return this;
        }

        public @NotNull EntryBuilder<S> failingWith(@NotNull Throwable failure) {
            this.factory = () -> {
                sneakyThrow(failure);
                throw new AssertionError("unreachable");
            };
            return this;
        }

        public @NotNull CompatEntry<S> build() {
            String capturedModId = modId;
            VersionPredicate capturedPredicate = CompatVersionPredicates.parse(range);
            int capturedPriority = priority;
            String capturedImplName = implName;
            Class<S> capturedType = serviceType;
            CompatFactory<S> capturedFactory = factory;

            return new CompatEntry<>() {
                @Override
                public @NotNull String modId() {
                    return capturedModId;
                }

                @Override
                public @NotNull VersionPredicate versionRange() {
                    return capturedPredicate;
                }

                @Override
                public int priority() {
                    return capturedPriority;
                }

                @Override
                public @NotNull String implementationName() {
                    return capturedImplName;
                }

                @Override
                public @NotNull Class<S> type() {
                    return capturedType;
                }

                @Override
                public @NotNull CompatFactory<S> factory() {
                    return capturedFactory;
                }
            };
        }

        @SuppressWarnings("unchecked")
        private static <T extends Throwable> void sneakyThrow(Throwable throwable) throws T {
            throw (T) throwable;
        }
    }
}
