package com.github.mkram17.bazaarutils.core.compat;

import com.github.mkram17.bazaarutils.testsupport.core.compat.CompatFixtures;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("CompatRegistry")
class CompatRegistryTest {
    @Nested
    @DisplayName("Activation & priority ordering")
    class ActivationAndPriorityOrdering {
        @Test
        void selectsLowestPriorityThenModIdThenImplementationName() {
            CompatEntry<FakeService> lateName = CompatFixtures.entry(FakeService.class)
                    .modId("alpha")
                    .priority(10)
                    .implName("ZCompat")
                    .returning(() -> "alpha-Z")
                    .build();
            CompatEntry<FakeService> earlyName = CompatFixtures.entry(FakeService.class)
                    .modId("alpha")
                    .priority(10)
                    .implName("ACompat")
                    .returning(() -> "alpha-A")
                    .build();
            CompatEntry<FakeService> laterModId = CompatFixtures.entry(FakeService.class)
                    .modId("beta")
                    .priority(10)
                    .implName("AAFirst")
                    .returning(() -> "beta-AA")
                    .build();
            CompatEntry<FakeService> higherPriority = CompatFixtures.entry(FakeService.class)
                    .modId("zeta")
                    .priority(1)
                    .implName("HighestCompat")
                    .returning(() -> "zeta-highest")
                    .build();

            Map<String, net.fabricmc.loader.api.Version> versions = Map.of(
                    "alpha", CompatFixtures.version("1.0.0"),
                    "beta", CompatFixtures.version("1.0.0"),
                    "zeta", CompatFixtures.version("1.0.0")
            );

            CompatRegistry priorityRegistry = CompatFixtures.registry(
                    List.of(lateName, earlyName, laterModId, higherPriority),
                    versions
            );
            assertEquals("zeta-highest", priorityRegistry.get(FakeService.class).orElseThrow().label());
            assertTrue(priorityRegistry.get(OtherService.class).isEmpty());

            CompatRegistry modIdTieRegistry = CompatFixtures.registry(
                    List.of(laterModId, lateName),
                    versions
            );
            assertEquals("alpha-Z", modIdTieRegistry.get(FakeService.class).orElseThrow().label());

            CompatRegistry implTieRegistry = CompatFixtures.registry(
                    List.of(lateName, earlyName),
                    versions
            );
            assertEquals("alpha-A", implTieRegistry.get(FakeService.class).orElseThrow().label());
        }

        @Test
        void fallsBackToLowerPriorityProviderWhenHigherPriorityModIsAbsentOrMismatched() {
            CompatEntry<FakeService> primary = CompatFixtures.entry(FakeService.class)
                    .modId("missing")
                    .priority(0)
                    .implName("MissingCompat")
                    .returning(() -> "missing")
                    .build();
            CompatEntry<FakeService> mismatched = CompatFixtures.entry(FakeService.class)
                    .modId("oldmod")
                    .range(">=2.0.0")
                    .priority(5)
                    .implName("OldCompat")
                    .returning(() -> "old")
                    .build();
            CompatEntry<FakeService> fallback = CompatFixtures.entry(FakeService.class)
                    .modId("backup")
                    .range(">=1.0.0")
                    .priority(10)
                    .implName("BackupCompat")
                    .returning(() -> "backup")
                    .build();

            CompatRegistry registry = CompatFixtures.registry(
                    List.of(primary, mismatched, fallback),
                    Map.of("oldmod", CompatFixtures.version("1.9.9"), "backup", CompatFixtures.version("1.2.0"))
            );

            assertEquals("backup", registry.get(FakeService.class).orElseThrow().label());
            assertInstanceOf(CompatStatus.ModAbsent.class, registry.statuses().get("missing/MissingCompat"));
            assertInstanceOf(CompatStatus.VersionMismatch.class, registry.statuses().get("oldmod/OldCompat"));
            assertInstanceOf(CompatStatus.Active.class, registry.statuses().get("backup/BackupCompat"));
        }

        @Test
        void returnsAllActiveProvidersInDeterministicOrderAndExcludesInactiveOnes() {
            CompatEntry<FakeService> lateName = CompatFixtures.entry(FakeService.class)
                    .modId("alpha")
                    .priority(10)
                    .implName("com.example.ZCompat")
                    .returning(() -> "alpha-Z")
                    .build();
            CompatEntry<FakeService> earlyName = CompatFixtures.entry(FakeService.class)
                    .modId("alpha")
                    .priority(10)
                    .implName("com.example.ACompat")
                    .returning(() -> "alpha-A")
                    .build();
            CompatEntry<FakeService> higherPriority = CompatFixtures.entry(FakeService.class)
                    .modId("zeta")
                    .priority(1)
                    .implName("com.example.HighestCompat")
                    .returning(() -> "zeta-highest")
                    .build();
            CompatEntry<FakeService> absent = CompatFixtures.entry(FakeService.class)
                    .modId("missing")
                    .priority(0)
                    .implName("com.example.MissingCompat")
                    .returning(() -> "missing")
                    .build();
            CompatEntry<FakeService> mismatched = CompatFixtures.entry(FakeService.class)
                    .modId("oldmod")
                    .range(">=2.0.0")
                    .priority(2)
                    .implName("com.example.OldCompat")
                    .returning(() -> "old")
                    .build();
            CompatEntry<FakeService> failed = CompatFixtures.entry(FakeService.class)
                    .modId("broken")
                    .priority(3)
                    .implName("com.example.BrokenCompat")
                    .failingWith(new IllegalStateException("boom"))
                    .build();

            CompatRegistry registry = CompatFixtures.registry(
                    List.of(lateName, absent, failed, earlyName, mismatched, higherPriority),
                    Map.of(
                            "alpha", CompatFixtures.version("1.0.0"),
                            "zeta", CompatFixtures.version("1.0.0"),
                            "oldmod", CompatFixtures.version("1.0.0"),
                            "broken", CompatFixtures.version("1.0.0")
                    )
            );

            assertEquals(
                    List.of("zeta-highest", "alpha-A", "alpha-Z"),
                    registry.all(FakeService.class).stream().map(FakeService::label).toList()
            );
            assertEquals(List.of(), registry.all(OtherService.class));
        }

        @Test
        void keysStatusesByModIdAndSimpleImplementationName() {
            CompatEntry<FakeService> fqcnEntry = CompatFixtures.entry(FakeService.class)
                    .modId("example")
                    .implName("com.example.pkg.FooCompat")
                    .returning(() -> "foo")
                    .build();

            CompatRegistry registry = CompatFixtures.registry(
                    List.of(fqcnEntry),
                    Map.of("example", CompatFixtures.version("1.0.0"))
            );

            assertInstanceOf(CompatStatus.Active.class, registry.statuses().get("example/FooCompat"));
            assertFalse(registry.statuses().containsKey("com.example.pkg.FooCompat"));
        }
    }

    @Nested
    @DisplayName("Version predicate gating")
    class VersionPredicateGating {
        @ParameterizedTest(name = "{0} vs {1} -> active={2}")
        @CsvSource(delimiter = '|', value = {
                ">=6.0.0          | 6.0.0        | true",
                ">=6.0.0          | 6.10.2+26.2  | true",
                ">=6.0.0          | 5.9.9        | false",
                ">=1.0.0 <2.0.0   | 1.5.0        | true",
                ">=1.0.0 <2.0.0   | 2.0.0        | false",
                "*                | 0.0.1-alpha  | true"
        })
        void gatesFactoryInvocationByVersionPredicate(String range, String installed, boolean expectActive) {
            AtomicBoolean factoryCalled = new AtomicBoolean(false);
            CompatEntry<FakeService> entry = CompatFixtures.entry(FakeService.class)
                    .modId("skyblocker")
                    .range(range)
                    .implName("SkyblockerCompat")
                    .factory(() -> {
                        factoryCalled.set(true);
                        return () -> "loaded";
                    })
                    .build();

            CompatRegistry registry = CompatFixtures.registry(
                    List.of(entry),
                    Map.of("skyblocker", CompatFixtures.version(installed))
            );

            assertEquals(expectActive, factoryCalled.get());
            assertEquals(expectActive, registry.get(FakeService.class).isPresent());
            if (expectActive) {
                CompatStatus.Active active =
                        assertInstanceOf(CompatStatus.Active.class, registry.statuses().get("skyblocker/SkyblockerCompat"));
                assertEquals("skyblocker", active.modId());
                assertEquals(installed, active.detectedVersion().getFriendlyString());
            } else {
                CompatStatus.VersionMismatch mismatch =
                        assertInstanceOf(CompatStatus.VersionMismatch.class, registry.statuses().get("skyblocker/SkyblockerCompat"));
                assertEquals("skyblocker", mismatch.modId());
                assertEquals(installed, mismatch.detectedVersion().getFriendlyString());
            }
        }

        @Test
        void doesNotInvokeFactoryWhenModIsAbsent() {
            AtomicBoolean factoryCalled = new AtomicBoolean(false);
            CompatEntry<FakeService> entry = CompatFixtures.entry(FakeService.class)
                    .modId("skyblocker")
                    .range(">=6.0.0")
                    .implName("SkyblockerFake")
                    .factory(() -> {
                        factoryCalled.set(true);
                        return () -> "loaded";
                    })
                    .build();

            CompatRegistry registry = CompatFixtures.registry(List.of(entry), Map.of());

            assertFalse(factoryCalled.get());
            assertTrue(registry.get(FakeService.class).isEmpty());
            CompatStatus.ModAbsent absent =
                    assertInstanceOf(CompatStatus.ModAbsent.class, registry.statuses().get("skyblocker/SkyblockerFake"));
            assertEquals("skyblocker", absent.modId());
        }

        @Test
        void rejectsInvalidVersionPredicate() {
            assertThrows(IllegalArgumentException.class, () -> CompatVersionPredicates.parse("not a valid >>> range"));
        }
    }

    @Nested
    @DisplayName("Failure containment & isolation")
    class FailureContainmentAndIsolation {
        @Test
        void isolatesLinkageErrorAndRuntimeExceptionsWithAndWithoutMessage() {
            CompatEntry<FakeService> linkageFail = CompatFixtures.entry(FakeService.class)
                    .modId("broken-linkage")
                    .priority(0)
                    .implName("LinkageBroken")
                    .failingWith(new NoClassDefFoundError("missing/OptionalClass"))
                    .build();
            CompatEntry<FakeService> runtimeWithMsg = CompatFixtures.entry(FakeService.class)
                    .modId("broken-msg")
                    .priority(1)
                    .implName("MsgBroken")
                    .failingWith(new IllegalStateException("boom"))
                    .build();
            CompatEntry<FakeService> runtimeNoMsg = CompatFixtures.entry(FakeService.class)
                    .modId("broken-nomsg")
                    .priority(2)
                    .implName("NoMsgBroken")
                    .failingWith(new IllegalStateException())
                    .build();
            CompatEntry<FakeService> working = CompatFixtures.entry(FakeService.class)
                    .modId("working")
                    .priority(3)
                    .implName("WorkingCompat")
                    .returning(() -> "ok")
                    .build();

            CompatRegistry registry = CompatFixtures.registry(
                    List.of(linkageFail, runtimeWithMsg, runtimeNoMsg, working),
                    Map.of(
                            "broken-linkage", CompatFixtures.version("1.0.0"),
                            "broken-msg", CompatFixtures.version("1.0.0"),
                            "broken-nomsg", CompatFixtures.version("1.0.0"),
                            "working", CompatFixtures.version("1.0.0")
                    )
            );

            CompatStatus.Failed linkageStatus =
                    assertInstanceOf(CompatStatus.Failed.class, registry.statuses().get("broken-linkage/LinkageBroken"));
            assertEquals("NoClassDefFoundError: missing/OptionalClass", linkageStatus.reason());

            CompatStatus.Failed msgStatus =
                    assertInstanceOf(CompatStatus.Failed.class, registry.statuses().get("broken-msg/MsgBroken"));
            assertEquals("IllegalStateException: boom", msgStatus.reason());

            CompatStatus.Failed noMsgStatus =
                    assertInstanceOf(CompatStatus.Failed.class, registry.statuses().get("broken-nomsg/NoMsgBroken"));
            assertEquals("IllegalStateException", noMsgStatus.reason());

            assertInstanceOf(CompatStatus.Active.class, registry.statuses().get("working/WorkingCompat"));
            assertEquals("ok", registry.get(FakeService.class).orElseThrow().label());
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    @FunctionalInterface
    interface FakeService {
        String label();
    }

    interface OtherService {}
}
