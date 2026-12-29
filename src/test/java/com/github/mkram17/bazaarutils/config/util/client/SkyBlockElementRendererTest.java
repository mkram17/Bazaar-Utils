package com.github.mkram17.bazaarutils.config.util.client;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;

import com.teamresourceful.resourcefulconfig.api.client.ResourcefulConfigElementRenderer;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryData;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import com.teamresourceful.resourcefulconfig.api.types.options.TranslatableValue;
import com.teamresourceful.resourcefulconfig.client.components.base.SpriteButton;
import com.teamresourceful.resourcefulconfig.client.components.options.types.NumberOptionWidget;
import com.teamresourceful.resourcefulconfig.client.components.options.types.StringOptionWidget;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("SkyBlockElementRenderer")
class SkyBlockElementRendererTest {
    private static final Component SELECT_TOOLTIP = Component.translatable("bazaarutils.ui.selector.select");
    private static final Component CUSTOM_TOOLTIP = Component.literal("Custom Tooltip");
    private static final Component NOTICE = Component.literal("Join SkyBlock to edit");

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    private static ResourcefulConfigEntryElement entryElement(ResourcefulConfigEntry entry) {
        ResourcefulConfigEntryElement element = mock(ResourcefulConfigEntryElement.class);
        when(element.entry()).thenReturn(entry);

        return element;
    }

    private static ResourcefulConfigValueEntry valueEntry(
            EntryType type,
            MutableComponent title,
            MutableComponent comment,
            int intValue,
            String stringValue
    ) {
        ResourcefulConfigValueEntry entry = mock(ResourcefulConfigValueEntry.class);
        EntryData options = mock(EntryData.class);
        TranslatableValue titleValue = mock(TranslatableValue.class);
        TranslatableValue commentValue = mock(TranslatableValue.class);

        when(titleValue.toComponent()).thenReturn(title);
        when(commentValue.toComponent()).thenReturn(comment);
        when(options.title()).thenReturn(titleValue);
        when(options.comment()).thenReturn(commentValue);
        when(entry.options()).thenReturn(options);
        when(entry.type()).thenReturn(type);
        when(entry.getInt()).thenReturn(intValue);
        when(entry.getString()).thenReturn(stringValue);

        return entry;
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("isAvailable returns false when off SkyBlock or components are unbound")
    void isAvailableReturnsFalseOffSkyBlock() {
        String previousPath = System.getProperty("sbapi.property_path");
        FabricLoader loader = mock(FabricLoader.class);
        ModContainer modContainer = mock(ModContainer.class);
        ModMetadata modMetadata = mock(ModMetadata.class);
        Version modVersion = mock(Version.class);
        Path tmpDir = Path.of(System.getProperty("java.io.tmpdir"));
        Mockito.lenient().when(modVersion.getFriendlyString()).thenReturn("0.0.0-test");
        Mockito.lenient().when(modMetadata.getId()).thenReturn("skyblock-api");
        Mockito.lenient().when(modMetadata.getVersion()).thenReturn(modVersion);
        Mockito.lenient().when(modContainer.getMetadata()).thenReturn(modMetadata);
        Mockito.lenient().when(loader.getModContainer("skyblock-api")).thenReturn(Optional.of(modContainer));
        Mockito.lenient().when(loader.getConfigDir()).thenReturn(tmpDir);
        Mockito.lenient().when(loader.getGameDir()).thenReturn(tmpDir);

        Minecraft stubMinecraft = mock(Minecraft.class);
        try (MockedStatic<FabricLoader> fabricLoader = Mockito.mockStatic(FabricLoader.class, Mockito.withSettings().strictness(org.mockito.quality.Strictness.LENIENT));
             MockedStatic<Minecraft> minecraft = Mockito.mockStatic(Minecraft.class, Mockito.withSettings().strictness(org.mockito.quality.Strictness.LENIENT))) {
            System.setProperty(
                    "sbapi.property_path",
                    tmpDir.resolve("bu-unit-sbapi.properties").toString()
            );
            fabricLoader.when(FabricLoader::getInstance).thenReturn(loader);
            minecraft.when(Minecraft::getInstance).thenReturn(stubMinecraft);
            assertFalse(SkyBlockElementRenderer.isAvailable());
        } finally {
            if (previousPath == null) {
                System.clearProperty("sbapi.property_path");
            } else {
                System.setProperty("sbapi.property_path", previousPath);
            }
        }
    }

    @Nested
    @DisplayName("requiringSkyBlock routing")
    class Routing {
        @Test
        @DisplayName("returns null when wrapper returns null without invoking rendererFactory")
        void returnsNullWhenWrapperReturnsNull() {
            AtomicBoolean factoryCalled = new AtomicBoolean();
            ResourcefulConfigElement element = mock(ResourcefulConfigElement.class);

            ResourcefulConfigElementRenderer.Factory factory3 = SkyBlockElementRenderer.requiringSkyBlock(
                    ignored -> null,
                    wrapped -> {
                        factoryCalled.set(true);
                        return mock(ResourcefulConfigElementRenderer.class);
                    },
                    NOTICE
            );
            ResourcefulConfigElementRenderer.Factory factory4 = SkyBlockElementRenderer.requiringSkyBlock(
                    ignored -> null,
                    wrapped -> {
                        factoryCalled.set(true);
                        return mock(ResourcefulConfigElementRenderer.class);
                    },
                    CUSTOM_TOOLTIP,
                    NOTICE
            );

            assertNull(factory3.create(element));
            assertNull(factory4.create(element));
            assertFalse(factoryCalled.get());
        }

        @Test
        @DisplayName("delegates to rendererFactory when SkyBlock is available")
        void delegatesWhenAvailable() {
            ResourcefulConfigEntryElement wrapped = entryElement(mock(ResourcefulConfigEntry.class));
            ResourcefulConfigElementRenderer delegate3 = mock(ResourcefulConfigElementRenderer.class);
            ResourcefulConfigElementRenderer delegate4 = mock(ResourcefulConfigElementRenderer.class);

            try (MockedStatic<SkyBlockElementRenderer> mocked =
                         Mockito.mockStatic(SkyBlockElementRenderer.class, Mockito.CALLS_REAL_METHODS)) {
                mocked.when(SkyBlockElementRenderer::isAvailable).thenReturn(true);

                var factory3 = SkyBlockElementRenderer.requiringSkyBlock(ignored -> wrapped, e -> delegate3, NOTICE);
                var factory4 = SkyBlockElementRenderer.requiringSkyBlock(ignored -> wrapped, e -> delegate4, CUSTOM_TOOLTIP, NOTICE);

                assertSame(delegate3, factory3.create(mock(ResourcefulConfigElement.class)));
                assertSame(delegate4, factory4.create(mock(ResourcefulConfigElement.class)));
            }
        }

        @Test
        @DisplayName("returns null when unavailable and wrapped entry is not a ResourcefulConfigValueEntry")
        void returnsNullWhenUnavailableAndNonValueEntry() {
            ResourcefulConfigEntryElement wrapped = entryElement(mock(ResourcefulConfigEntry.class));

            try (MockedStatic<SkyBlockElementRenderer> mocked =
                         Mockito.mockStatic(SkyBlockElementRenderer.class, Mockito.CALLS_REAL_METHODS)) {
                mocked.when(SkyBlockElementRenderer::isAvailable).thenReturn(false);

                var factory3 = SkyBlockElementRenderer.requiringSkyBlock(
                        ignored -> wrapped,
                        element -> mock(ResourcefulConfigElementRenderer.class),
                        NOTICE
                );
                var factory4 = SkyBlockElementRenderer.requiringSkyBlock(
                        ignored -> wrapped,
                        element -> mock(ResourcefulConfigElementRenderer.class),
                        CUSTOM_TOOLTIP,
                        NOTICE
                );

                assertNull(factory3.create(mock(ResourcefulConfigElement.class)));
                assertNull(factory4.create(mock(ResourcefulConfigElement.class)));
            }
        }

        private static Minecraft mockMinecraftWithFont() {
            Minecraft minecraft = mock(Minecraft.class);
            Font font = mock(Font.class);
            Mockito.lenient().when(font.plainSubstrByWidth(anyString(), anyInt()))
                    .thenAnswer(inv -> inv.getArgument(0));
            Mockito.lenient().when(font.plainSubstrByWidth(anyString(), anyInt(), anyBoolean()))
                    .thenAnswer(inv -> inv.getArgument(0));
            try {
                var fontField = Minecraft.class.getField("font");
                fontField.setAccessible(true);
                fontField.set(minecraft, font);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Failed to assign Minecraft.font for test", e);
            }

            return minecraft;
        }

        @Test
        @DisplayName("builds locked renderer with read-only INTEGER widget and disabled reset button for 3-arg overload")
        void buildsLockedRendererForIntegerEntry() {
            MutableComponent title = Component.literal("Slot Index");
            MutableComponent comment = Component.literal("Target container slot");
            ResourcefulConfigValueEntry entry = valueEntry(EntryType.INTEGER, title, comment, 13, "13");
            ResourcefulConfigEntryElement wrapped = entryElement(entry);

            Minecraft mc = mockMinecraftWithFont();

            try (MockedStatic<SkyBlockElementRenderer> mocked =
                         Mockito.mockStatic(SkyBlockElementRenderer.class, Mockito.CALLS_REAL_METHODS);
                 MockedStatic<Minecraft> minecraft = Mockito.mockStatic(Minecraft.class)) {
                mocked.when(SkyBlockElementRenderer::isAvailable).thenReturn(false);
                minecraft.when(Minecraft::getInstance).thenReturn(mc);

                var factory = SkyBlockElementRenderer.requiringSkyBlock(
                        ignored -> wrapped,
                        element -> mock(ResourcefulConfigElementRenderer.class),
                        NOTICE
                );

                ResourcefulConfigElementRenderer renderer = factory.create(mock(ResourcefulConfigElement.class));
                assertNotNull(renderer);
                assertEquals(title, renderer.title());
                assertEquals(comment, renderer.description());

                List<AbstractWidget> widgets = renderer.widgets();
                assertEquals(3, widgets.size());
                assertInstanceOf(SpriteButton.class, widgets.get(0));
                assertEquals(SELECT_TOOLTIP, widgets.get(0).getMessage());

                NumberOptionWidget<?> valueWidget = assertInstanceOf(NumberOptionWidget.class, widgets.get(1));
                assertFalse(valueWidget.active);
                assertEquals("13", valueWidget.getValue());

                assertInstanceOf(SpriteButton.class, widgets.get(2));
                assertFalse(widgets.get(2).active);
            }
        }

        @Test
        @DisplayName("builds locked renderer with read-only STRING widget and custom tooltip for 4-arg overload")
        void buildsLockedRendererForStringEntryWithCustomTooltip() {
            MutableComponent title = Component.literal("Item ID");
            MutableComponent comment = Component.literal("Selected item");
            ResourcefulConfigValueEntry entry = valueEntry(EntryType.STRING, title, comment, 0, "HYPERION");
            ResourcefulConfigEntryElement wrapped = entryElement(entry);

            Minecraft mc = mockMinecraftWithFont();

            try (MockedStatic<SkyBlockElementRenderer> mocked =
                         Mockito.mockStatic(SkyBlockElementRenderer.class, Mockito.CALLS_REAL_METHODS);
                 MockedStatic<Minecraft> minecraft = Mockito.mockStatic(Minecraft.class)) {
                mocked.when(SkyBlockElementRenderer::isAvailable).thenReturn(false);
                minecraft.when(Minecraft::getInstance).thenReturn(mc);

                var factory = SkyBlockElementRenderer.requiringSkyBlock(
                        ignored -> wrapped,
                        element -> mock(ResourcefulConfigElementRenderer.class),
                        CUSTOM_TOOLTIP,
                        NOTICE
                );

                ResourcefulConfigElementRenderer renderer = factory.create(mock(ResourcefulConfigElement.class));
                assertNotNull(renderer);
                assertEquals(title, renderer.title());
                assertEquals(comment, renderer.description());

                List<AbstractWidget> widgets = renderer.widgets();
                assertEquals(3, widgets.size());
                assertInstanceOf(SpriteButton.class, widgets.get(0));
                assertEquals(CUSTOM_TOOLTIP, widgets.get(0).getMessage());

                StringOptionWidget valueWidget = assertInstanceOf(StringOptionWidget.class, widgets.get(1));
                assertFalse(valueWidget.active);
                assertEquals("HYPERION", valueWidget.getValue());

                assertInstanceOf(SpriteButton.class, widgets.get(2));
                assertFalse(widgets.get(2).active);
            }
        }
    }
}
