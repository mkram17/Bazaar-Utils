package com.github.mkram17.bazaarutils;

import com.github.mkram17.bazaarutils.core.compat.CompatEntry;
import com.github.mkram17.bazaarutils.core.compat.CompatRegistry;
import com.github.mkram17.bazaarutils.core.compat.interfaces.ContainerTopClearanceCompat;
import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.core.compat.CompatFixtures;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("BazaarUtils general debug dump")
class BazaarUtilsGeneralDumpTest {
    @Test
    void generalDumpFormatsAllFourCompatStatusVariants() {
        try (FabricRuntimeFixture fabric = new FabricRuntimeFixture();
             TestEventBusFixture eventBus = new TestEventBusFixture();
             MockedStatic<Minecraft> minecraftMock = Mockito.mockStatic(Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
            Minecraft client = Mockito.mock(Minecraft.class);
            Mockito.when(client.getGameProfile())
                    .thenReturn(new GameProfile(UUID.fromString("00000000-0000-0000-0000-000000000001"), "TestPlayer"));
            minecraftMock.when(Minecraft::getInstance).thenReturn(client);

            CompatEntry<ContainerTopClearanceCompat> activeEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                    .modId("active_mod")
                    .range(">=1.0.0")
                    .implName("ActiveCompat")
                    .returning(() -> 12)
                    .build();
            CompatEntry<ContainerTopClearanceCompat> absentEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                    .modId("absent_mod")
                    .implName("AbsentCompat")
                    .returning(() -> 12)
                    .build();
            CompatEntry<ContainerTopClearanceCompat> mismatchEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                    .modId("old_mod")
                    .range(">=2.0.0")
                    .implName("MismatchCompat")
                    .returning(() -> 12)
                    .build();
            CompatEntry<ContainerTopClearanceCompat> failedEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                    .modId("broken_mod")
                    .implName("FailedCompat")
                    .failingWith(new IllegalStateException("compat boom"))
                    .build();

            CompatRegistry registry = CompatFixtures.registry(
                    List.of(activeEntry, absentEntry, mismatchEntry, failedEntry),
                    Map.of(
                            "active_mod", CompatFixtures.version("1.4.0"),
                            "old_mod", CompatFixtures.version("1.0.0"),
                            "broken_mod", CompatFixtures.version("1.0.0")
                    )
            );

            DebugDumpEntry.Live generalEntry = (DebugDumpEntry.Live) BazaarUtils.generalDump(registry);
            DebugDumps dumps = new DebugDumps(List.of(generalEntry));
            String body = dumps.build(generalEntry).toPlainBody();

            assertTrue(body.contains("active_mod/ActiveCompat=Active(active_mod 1.4.0)"), body);
            assertTrue(body.contains("absent_mod/AbsentCompat=ModAbsent(absent_mod)"), body);
            assertTrue(body.contains("old_mod/MismatchCompat=VersionMismatch(old_mod 1.0.0 !~ >=2.0.0)"), body);
            assertTrue(body.contains("broken_mod/FailedCompat=Failed(broken_mod: IllegalStateException: compat boom)"), body);
            assertTrue(body.contains("Extensions: "), body);
            assertTrue(body.contains("Modules: "), body);
            assertFalse(body.contains("Stereotypes:"), body);
            assertFalse(body.contains("Wired Lists:"), body);
        } finally {
            ErrorReport.setDefaultResolver(null);
        }
    }
}
