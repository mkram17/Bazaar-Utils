package com.github.mkram17.bazaarutils.config.util.client;

import com.github.mkram17.bazaarutils.config.util.api.ItemElement;
import com.github.mkram17.bazaarutils.config.util.api.ValueElement;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;

import com.teamresourceful.resourcefulconfig.api.client.ResourcefulConfigElementRenderer;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryData;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import com.teamresourceful.resourcefulconfig.api.types.options.TranslatableValue;
import com.teamresourceful.resourcefulconfig.client.components.base.SpriteButton;
import com.teamresourceful.resourcefulconfig.client.components.options.types.NumberOptionWidget;
import com.teamresourceful.resourcefulconfig.client.components.options.types.StringOptionWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;
import tech.thatgravyboat.skyblockapi.api.location.LocationAPI;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("SkyBlockElementRenderer")
class SkyBlockElementRendererTest {
    private static final Component SELECT_TOOLTIP = Component.translatable("bazaarutils.ui.selector.select");
    private static final Component CUSTOM_TOOLTIP = Component.literal("Custom Tooltip");
    private static final Component NOTICE = Component.literal("Join SkyBlock to edit");

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    private static ValueElement valueElement(ResourcefulConfigValueEntry entry) {
        return new ItemElement(entry, "");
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

    private static void installMockFont(Minecraft client) {
        Font font = mock(Font.class, Mockito.withSettings().strictness(Strictness.LENIENT));
        when(font.plainSubstrByWidth(anyString(), anyInt())).thenAnswer(inv -> inv.getArgument(0));
        when(font.plainSubstrByWidth(anyString(), anyInt(), anyBoolean())).thenAnswer(inv -> inv.getArgument(0));
        try {
            var fontField = Minecraft.class.getField("font");
            fontField.setAccessible(true);
            fontField.set(client, font);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to assign Minecraft.font for test", e);
        }
    }

    @Nested
    @Tag("unit")
    @DisplayName("requiringSkyBlock routing")
    class Routing {
        @Test
        @DisplayName("returns null when wrapper returns null without invoking rendererFactory")
        void returnsNullWhenWrapperReturnsNull() {
            AtomicBoolean factoryCalled = new AtomicBoolean();
            ResourcefulConfigElement element = mock(ResourcefulConfigElement.class);

            var factory3 = SkyBlockElementRenderer.requiringSkyBlock(
                    ignored -> null,
                    wrapped -> {
                        factoryCalled.set(true);
                        return mock(ResourcefulConfigElementRenderer.class);
                    },
                    NOTICE
            );
            var factory4 = SkyBlockElementRenderer.requiringSkyBlock(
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
            ValueElement wrapped = valueElement(mock(ResourcefulConfigValueEntry.class));
            ResourcefulConfigElementRenderer delegate3 = mock(ResourcefulConfigElementRenderer.class);
            ResourcefulConfigElementRenderer delegate4 = mock(ResourcefulConfigElementRenderer.class);

            try (MockedStatic<SkyBlockElementRenderer> mocked =
                         Mockito.mockStatic(SkyBlockElementRenderer.class, Mockito.CALLS_REAL_METHODS)) {
                mocked.when(SkyBlockElementRenderer::isAvailable).thenReturn(true);

                var factory3 = SkyBlockElementRenderer.requiringSkyBlock(ignored -> wrapped, element -> delegate3, NOTICE);
                var factory4 = SkyBlockElementRenderer.requiringSkyBlock(ignored -> wrapped, element -> delegate4, CUSTOM_TOOLTIP, NOTICE);

                assertSame(delegate3, factory3.create(mock(ResourcefulConfigElement.class)));
                assertSame(delegate4, factory4.create(mock(ResourcefulConfigElement.class)));
            }
        }
    }

    @Nested
    @Tag("integration")
    @Tag("headless-runtime")
    @DisplayName("isAvailable and locked widgets")
    class AvailabilityAndWidgets {
        @Order(1)
        @RegisterExtension
        final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

        @Order(2)
        @RegisterExtension
        final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

        @Test
        @DisplayName("isAvailable reports false off SkyBlock or when unbound and true when on SkyBlock with player/level")
        void isAvailableChecksSkyBlockAndClientState() {
            LocationAPI location = LocationAPI.INSTANCE;
            boolean previousOnSkyBlock = location.isOnSkyBlock();
            try {
                setOnSkyBlock(false);
                assertFalse(SkyBlockElementRenderer.isAvailable());

                setOnSkyBlock(true);
                // MinecraftTestSupport.bootstrap() already binds Items.AIR components.
                assertTrue(SkyBlockElementRenderer.isAvailable());
            } finally {
                setOnSkyBlock(previousOnSkyBlock);
            }
        }

        @Test
        @DisplayName("builds locked INTEGER renderer and handles NoticeButton press safely")
        void buildsLockedRendererForIntegerEntryAndPressesNoticeButton() {
            installMockFont(minecraft.client());
            MutableComponent title = Component.literal("Slot Index");
            MutableComponent comment = Component.literal("Target container slot");
            ResourcefulConfigValueEntry entry = valueEntry(EntryType.INTEGER, title, comment, 13, "13");
            ValueElement wrapped = valueElement(entry);

            try (MockedStatic<SkyBlockElementRenderer> mocked =
                         Mockito.mockStatic(SkyBlockElementRenderer.class, Mockito.CALLS_REAL_METHODS)) {
                mocked.when(SkyBlockElementRenderer::isAvailable).thenReturn(false);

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
                SpriteButton noticeButton = assertInstanceOf(SpriteButton.class, widgets.get(0));
                assertEquals(SELECT_TOOLTIP, noticeButton.getMessage());
                minecraft.withGui(mock(Gui.class));
                assertDoesNotThrow(() -> noticeButton.onClick(new MouseButtonEvent(0, 0, new MouseButtonInfo(0, 0)), false));

                NumberOptionWidget<?> valueWidget = assertInstanceOf(NumberOptionWidget.class, widgets.get(1));
                assertFalse(valueWidget.active);
                assertEquals("13", valueWidget.getValue());

                assertInstanceOf(SpriteButton.class, widgets.get(2));
                assertFalse(widgets.get(2).active);
            }
        }

        @Test
        @DisplayName("builds locked STRING renderer with custom tooltip for 4-arg overload")
        void buildsLockedRendererForStringEntryWithCustomTooltip() {
            installMockFont(minecraft.client());
            MutableComponent title = Component.literal("Item ID");
            MutableComponent comment = Component.literal("Selected item");
            ResourcefulConfigValueEntry entry = valueEntry(EntryType.STRING, title, comment, 0, "HYPERION");
            ValueElement wrapped = valueElement(entry);

            try (MockedStatic<SkyBlockElementRenderer> mocked =
                         Mockito.mockStatic(SkyBlockElementRenderer.class, Mockito.CALLS_REAL_METHODS)) {
                mocked.when(SkyBlockElementRenderer::isAvailable).thenReturn(false);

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

        private static void setOnSkyBlock(boolean value) {
            try {
                var field = LocationAPI.class.getDeclaredField("isOnSkyBlock");
                field.setAccessible(true);
                field.setBoolean(null, value);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Failed to set LocationAPI.isOnSkyBlock", e);
            }
        }
    }
}
