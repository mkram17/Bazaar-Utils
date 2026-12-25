package com.github.mkram17.bazaarutils.core.compat;

import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompatRegistryTest {
    @Test
    void doesNotInvokeFactoryWhenModIsAbsent() {
        AtomicBoolean factoryCalled = new AtomicBoolean(false);
        CompatRegistry registry = new CompatRegistry(
                List.of(entry("skyblocker", ">=6.0.0", 0, "SkyblockerFake", () -> {
                    factoryCalled.set(true);

                    return () -> "loaded";
                })),
                modId -> Optional.empty()
        );

        assertFalse(factoryCalled.get());
        assertTrue(registry.get(FakeService.class).isEmpty());
        assertInstanceOf(CompatStatus.ModAbsent.class, registry.statuses().get("SkyblockerFake"));
    }

    @Test
    void reportsVersionMismatchWithoutLoadingFactory() {
        AtomicBoolean factoryCalled = new AtomicBoolean(false);
        CompatRegistry registry = new CompatRegistry(
                List.of(entry("skyblocker", ">=6.0.0", 0, "SkyblockerOld", () -> {
                    factoryCalled.set(true);

                    return () -> "old";
                })),
                modId -> Optional.of(version("5.9.9"))
        );

        assertFalse(factoryCalled.get());
        assertTrue(registry.get(FakeService.class).isEmpty());
        CompatStatus.VersionMismatch mismatch =
                assertInstanceOf(CompatStatus.VersionMismatch.class, registry.statuses().get("SkyblockerOld"));
        assertEquals("skyblocker", mismatch.modId());
    }

    @Test
    void activatesMatchingProviderAndCapturesFailures() {
        CompatRegistry registry = new CompatRegistry(
                List.of(
                        entry("failing-mod", "*", 0, "BrokenCompat", () -> {
                            throw new IllegalStateException("boom");
                        }),
                        entry("skyblocker", ">=6.0.0", 1, "WorkingCompat", () -> () -> "ok")
                ),
                modId -> Optional.of(version("6.10.2+26.2"))
        );

        assertInstanceOf(CompatStatus.Failed.class, registry.statuses().get("BrokenCompat"));
        assertInstanceOf(CompatStatus.Active.class, registry.statuses().get("WorkingCompat"));
        assertEquals("ok", registry.get(FakeService.class).orElseThrow().label());
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static CompatEntry<FakeService> entry(
            String modId,
            String range,
            int priority,
            String implName,
            CompatFactory<FakeService> factory
    ) {
        return new CompatEntry<>() {
            @Override
            public @NotNull String modId() {
                return modId;
            }

            @Override
            public @NotNull VersionPredicate versionRange() {
                return CompatVersionPredicates.parse(range);
            }

            @Override
            public int priority() {
                return priority;
            }

            @Override
            public @NotNull String implementationName() {
                return implName;
            }

            @Override
            public @NotNull Class<FakeService> type() {
                return FakeService.class;
            }

            @Override
            public @NotNull CompatFactory<FakeService> factory() {
                return factory;
            }
        };
    }

    private static Version version(String raw) {
        try {
            return Version.parse(raw);
        } catch (VersionParsingException exception) {
            throw new AssertionError(exception);
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    @FunctionalInterface
    interface FakeService {
        String label();
    }
}
