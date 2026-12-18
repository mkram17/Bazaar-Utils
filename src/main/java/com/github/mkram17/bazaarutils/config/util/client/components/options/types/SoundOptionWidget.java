package com.github.mkram17.bazaarutils.config.util.client.components.options.types;

import com.github.mkram17.bazaarutils.config.util.client.components.options.AbstractSelectorOverlay;
import com.github.mkram17.bazaarutils.config.util.client.components.options.SelectorOptionWidget;
import com.github.mkram17.bazaarutils.config.util.client.components.options.types.selector.SoundCategoryHeader;
import com.github.mkram17.bazaarutils.config.util.client.components.options.types.selector.SoundCell;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerController;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundEntry;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundsRepo;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import com.teamresourceful.resourcefulconfig.client.UIConstants;
import com.teamresourceful.resourcefulconfig.client.components.ModSprites;
import com.teamresourceful.resourcefulconfig.client.components.base.ListWidget;
import com.teamresourceful.resourcefulconfig.client.components.options.text.TextBox;
import com.teamresourceful.resourcefulconfig.client.screens.base.CloseableScreen;
import com.teamresourceful.resourcefulconfig.client.utils.ListenableState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class SoundOptionWidget extends SelectorOptionWidget {
    protected static final Component SEARCH = Component.translatable("bazaarutils.rconfig.ui.constant.search");
    protected static final Component NO_RESULTS = Component.translatable("bazaarutils.rconfig.ui.constant.no_results");

    private final List<SoundEntry> sounds;
    private final Supplier<String> getter;
    private final Consumer<String> setter;

    public SoundOptionWidget(
            List<SoundEntry> sounds,
            Supplier<String> getter,
            Consumer<String> setter
    ) {
        super(ModSprites.EDIT, SELECT);
        this.sounds = sounds;
        this.getter = getter;
        this.setter = setter;
    }

    @Override
    public void onPress(@NotNull InputWithModifiers modifiers) {
        Minecraft.getInstance().gui.setScreen(new SoundSelector(this));
    }

    public static class SoundSelector extends AbstractSelectorOverlay implements CloseableScreen {
        private static final int PADDING = 4;
        private static final int SPACING = 2;
        private static final int OVERLAY_WIDTH = 228;
        private static final int SEARCH_HEIGHT = 14;
        private static final int LIST_HEIGHT = 148;

        private static final float PREVIEW_VOLUME = 1.0f;
        private static final float PREVIEW_PITCH = 1.0f;

        private final SoundOptionWidget source;
        private final Consumer<String> setter;
        private final List<SoundEntry> allSounds;
        private List<SoundEntry> filteredSounds;

        private final Set<String> collapsedCategories = new HashSet<>();
        private final Set<String> searchCollapsedCategories = new HashSet<>();
        private String activeSearchQuery = "";

        private TextBox searchBox;
        private SoundCategoryListWidget soundList;

        private @Nullable SoundInstance activePreview;
        private @Nullable Identifier activePreviewId;
        private final List<PendingStop> pendingStops = new ArrayList<>();

        public SoundSelector(SoundOptionWidget source) {
            this.source = source;
            this.setter = source.setter;
            this.allSounds = source.sounds;
            this.filteredSounds = new ArrayList<>(allSounds);
        }

        private int overlayHeight() {
            return PADDING * 2 + SEARCH_HEIGHT + SPACING + LIST_HEIGHT;
        }

        private void togglePreview(Identifier soundId) {
            boolean samePlaying = Objects.equals(activePreviewId, soundId) && isPreviewPlaying(soundId);
            stopActivePreview();
            if (samePlaying) return;

            activePreview = PlayerController.playSoundPreview(soundId, PREVIEW_VOLUME, PREVIEW_PITCH, AudioSource.UI);
            activePreviewId = activePreview != null ? soundId : null;
        }

        private boolean isPreviewPlaying(Identifier soundId) {
            if (!Objects.equals(activePreviewId, soundId) || activePreview == null) return false;
            if (!PlayerController.isSoundActive(activePreview)) {
                activePreview = null;
                activePreviewId = null;
                return false;
            }
            return true;
        }

        private void stopActivePreview() {
            if (activePreview != null) {
                SoundInstance previous = activePreview;
                activePreview = null;
                activePreviewId = null;
                PlayerController.stopSound(previous);
                // Re-issue stop across subsequent ticks in case SoundEngine's async buffer/stream
                // future finishes loading and calls Channel#play() after the initial stop().
                pendingStops.add(new PendingStop(previous, 20));
            }
        }

        @Override
        public void tick() {
            super.tick();
            if (!pendingStops.isEmpty()) {
                pendingStops.removeIf(pending -> {
                    PlayerController.stopSound(pending.instance);
                    return --pending.ticksRemaining <= 0;
                });
            }
        }

        private static final class PendingStop {
            final SoundInstance instance;
            int ticksRemaining;

            PendingStop(SoundInstance instance, int ticksRemaining) {
                this.instance = instance;
                this.ticksRemaining = ticksRemaining;
            }
        }

        private Set<String> activeCollapsedSet() {
            return activeSearchQuery.isEmpty() ? collapsedCategories : searchCollapsedCategories;
        }

        private void toggleCategory(String categoryKey, boolean snapToHeader) {
            Set<String> collapsedSet = activeCollapsedSet();
            if (!collapsedSet.remove(categoryKey)) {
                collapsedSet.add(categoryKey);
            }

            int preservedScroll = soundList.currentScroll();
            Map<String, Integer> headerOffsets = populateList(null);

            if (snapToHeader) {
                Integer headerOffset = headerOffsets.get(categoryKey);
                soundList.scrollToPixel(headerOffset != null ? headerOffset : 0);
            } else {
                soundList.scrollToPixel(preservedScroll);
            }
        }

        private Map<String, Integer> populateList(@Nullable Identifier scrollTargetId) {
            soundList.clear();

            Map<String, List<SoundEntry>> grouped = groupByCategory(filteredSounds);
            Identifier currentId = SoundsRepo.resolve(source.getter.get());
            Set<String> collapsedSet = activeCollapsedSet();

            Map<String, Integer> headerOffsets = new HashMap<>();
            int cursorY = 0;
            int targetRowY = -1;

            for (Map.Entry<String, List<SoundEntry>> group : grouped.entrySet()) {
                String categoryKey = group.getKey();
                List<SoundEntry> entries = group.getValue();
                if (entries.isEmpty()) continue;

                String categoryLabel = entries.getFirst().categoryLabel();
                boolean collapsed = collapsedSet.contains(categoryKey);

                headerOffsets.put(categoryKey, cursorY);
                soundList.add(new SoundCategoryHeader(
                        categoryKey,
                        categoryLabel,
                        entries.size(),
                        collapsed,
                        soundList,
                        () -> toggleCategory(categoryKey, false)
                ));
                cursorY += SoundCategoryHeader.HEIGHT;

                if (collapsed) continue;

                for (SoundEntry sound : entries) {
                    boolean selected = sound.id().equals(currentId);
                    if (scrollTargetId != null && sound.id().equals(scrollTargetId) && targetRowY < 0) {
                        targetRowY = cursorY;
                    }

                    soundList.add(new SoundCell(
                            sound,
                            selected,
                            soundList,
                            () -> isPreviewPlaying(sound.id()),
                            () -> togglePreview(sound.id()),
                            () -> {
                                stopActivePreview();
                                this.setter.accept(sound.canonicalId());
                                onClose();
                            }
                    ));
                    cursorY += SoundCell.HEIGHT;
                }
            }

            if (targetRowY >= 0) {
                int centeredY = Math.max(0, targetRowY - (LIST_HEIGHT - SoundCell.HEIGHT) / 2);
                soundList.scrollToPixel(centeredY);
            } else if (scrollTargetId != null) {
                soundList.scrollToPixel(0);
            }

            return headerOffsets;
        }

        private static Map<String, List<SoundEntry>> groupByCategory(List<SoundEntry> sounds) {
            Map<String, List<SoundEntry>> buckets = new LinkedHashMap<>();
            for (SoundEntry sound : sounds) {
                buckets.computeIfAbsent(sound.categoryKey(), ignored -> new ArrayList<>()).add(sound);
            }

            List<Map.Entry<String, List<SoundEntry>>> sorted = new ArrayList<>(buckets.entrySet());
            sorted.sort(Comparator.comparing(
                    entry -> entry.getValue().getFirst().categoryLabel(),
                    String.CASE_INSENSITIVE_ORDER
            ));

            Map<String, List<SoundEntry>> ordered = new LinkedHashMap<>(sorted.size());
            for (Map.Entry<String, List<SoundEntry>> entry : sorted) {
                ordered.put(entry.getKey(), entry.getValue());
            }
            return ordered;
        }

        private void applySearch(String rawQuery) {
            activeSearchQuery = rawQuery.toLowerCase(Locale.ROOT).trim();
            searchCollapsedCategories.clear();
            filteredSounds = allSounds.stream()
                    .filter(entry -> entry.matchesQuery(activeSearchQuery))
                    .toList();

            populateList(null);
            soundList.scrollToPixel(0);
        }

        @Override
        protected void init() {
            ow = OVERLAY_WIDTH;
            oh = overlayHeight();

            oy = (source.getY() + source.getHeight() + SPACING + oh <= this.height)
                    ? source.getY() + source.getHeight() + SPACING
                    : Math.max(0, source.getY() - oh - SPACING);

            int centerX = source.getX() + source.getWidth() / 2;
            ox = Mth.clamp(centerX - ow / 2, 0, Math.max(0, this.width - ow));

            ListenableState<String> searchState = ListenableState.of(activeSearchQuery);
            searchState.registerListener(this::applySearch);

            this.searchBox = new TextBox(ow - PADDING * 2, SEARCH_HEIGHT, searchState) {
                @Override
                public void extractWidgetRenderState(@NonNull GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, ModSprites.BUTTON, getX(), getY(), getWidth(), getHeight());
                    super.extractWidgetRenderState(graphics, mouseX, mouseY, delta);
                }
            };
            this.searchBox.setPosition(ox + PADDING, oy + PADDING);
            this.searchBox.setPlaceholder(SEARCH.getString(), UIConstants.TEXT_PARAGRAPH);
            addRenderableWidget(this.searchBox);

            int listX = ox + PADDING;
            int listY = oy + PADDING + SEARCH_HEIGHT + SPACING;
            int listWidth = ow - PADDING * 2;
            this.soundList = addRenderableWidget(new SoundCategoryListWidget(
                    listX,
                    listY,
                    listWidth,
                    LIST_HEIGHT,
                    categoryKey -> toggleCategory(categoryKey, true)
            ));

            Identifier selectedId = SoundsRepo.resolve(source.getter.get());
            populateList(selectedId);
        }

        @Override
        public void extractBackground(@NotNull GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractBackground(graphics, mouseX, mouseY, delta);

            if (filteredSounds.isEmpty()) {
                int textY = oy + PADDING + SEARCH_HEIGHT + SPACING + (LIST_HEIGHT - this.font.lineHeight) / 2;
                graphics.centeredText(this.font, NO_RESULTS, ox + ow / 2, textY, UIConstants.TEXT_PARAGRAPH);
            }
        }

        @Override
        public boolean charTyped(CharacterEvent input) {
            if (searchBox != null && !searchBox.isFocused()) {
                setInitialFocus(searchBox);
                return searchBox.charTyped(input);
            }

            return super.charTyped(input);
        }

        @Override
        public void onClose() {
            stopActivePreview();
            super.onClose();
        }

        @Override
        public void onClosed(@Nullable Screen replacement) {
            stopActivePreview();
        }

        @Override
        public void removed() {
            stopActivePreview();
            super.removed();
        }
    }

    /**
     * Scrollable {@link ListWidget} supporting collapsible category sections and a sticky
     * pinned header for the currently-in-view category that can be clicked to collapse and escape it.
     */
    private static final class SoundCategoryListWidget extends ListWidget implements SoundCategoryHeader.SoundListViewport {
        private static final int SCROLLBAR_RESERVE = 6;

        private final Consumer<String> onStickyHeaderClick;

        private @Nullable SoundCategoryHeader activeStickyHeader;
        private int stickyY;
        private int stickyContentWidth;

        public SoundCategoryListWidget(
                int x,
                int y,
                int width,
                int height,
                Consumer<String> onStickyHeaderClick
        ) {
            super(x, y, width, height);
            this.onStickyHeaderClick = onStickyHeaderClick;
        }

        public int currentScroll() {
            if (this.items.isEmpty()) return 0;
            updateLastHeight();
            return Math.max(0, (getY() + 1) - this.items.getFirst().getY());
        }

        public void scrollToPixel(int targetY) {
            updateLastHeight();
            int current = currentScroll();
            double delta = current - Math.max(0, targetY);
            super.mouseScrolled(0, 0, 0, delta / 10.0);
            updateLastHeight();
        }

        private int computeTotalContentHeight() {
            int total = 0;
            for (Item item : this.items) {
                total += item.getHeight();
            }
            return total;
        }

        private void resolveStickyHeader() {
            SoundCategoryHeader candidate = null;
            SoundCategoryHeader nextHeader = null;

            for (Item item : this.items) {
                if (!(item instanceof SoundCategoryHeader header)) continue;

                if (header.getY() < getY()) {
                    candidate = header;
                } else {
                    nextHeader = header;
                    break;
                }
            }

            if (candidate == null || candidate.isCollapsed()) {
                this.activeStickyHeader = null;
                this.stickyY = getY();
                return;
            }

            this.activeStickyHeader = candidate;
            int pinnedY = getY();
            if (nextHeader != null && nextHeader.getY() < pinnedY + SoundCategoryHeader.HEIGHT) {
                pinnedY = nextHeader.getY() - SoundCategoryHeader.HEIGHT;
            }
            this.stickyY = pinnedY;
        }

        private int stickyVisibleBottom() {
            if (activeStickyHeader == null) return getY();
            return Math.max(getY(), stickyY + SoundCategoryHeader.HEIGHT);
        }

        private boolean isOverStickyHeader(double mouseX, double mouseY) {
            if (activeStickyHeader == null) return false;
            return mouseX >= getX()
                    && mouseX < getX() + stickyContentWidth
                    && mouseY >= getY()
                    && mouseY < stickyVisibleBottom();
        }

        @Override
        public boolean isRowVisible(int rowY, int rowHeight) {
            return rowY + rowHeight > getY() && rowY < getY() + getHeight();
        }

        @Override
        public boolean isMouseInContent(double mouseX, double mouseY) {
            if (!isMouseOver(mouseX, mouseY)) return false;
            if (mouseX >= getX() + stickyContentWidth) return false;
            return !isOverStickyHeader(mouseX, mouseY);
        }

        @Override
        public void extractWidgetRenderState(@NotNull GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
            int totalHeight = computeTotalContentHeight();
            boolean showsScrollBar = totalHeight > getHeight();
            this.stickyContentWidth = getWidth() - (showsScrollBar ? SCROLLBAR_RESERVE : 0);

            updateLastHeight();
            resolveStickyHeader();

            super.extractWidgetRenderState(graphics, mouseX, mouseY, partialTicks);

            resolveStickyHeader();
            if (activeStickyHeader != null) {
                boolean hovered = isOverStickyHeader(mouseX, mouseY);
                graphics.enableScissor(getX(), getY(), getX() + stickyContentWidth, getY() + getHeight());
                activeStickyHeader.renderSticky(graphics, getX(), stickyY, stickyContentWidth, hovered);
                graphics.disableScissor();

                if (hovered) {
                    graphics.requestCursor(CursorTypes.POINTING_HAND);
                }
            }
        }

        @Override
        public boolean mouseClicked(@NotNull MouseButtonEvent event, boolean bl) {
            if (isMouseOver(event.x(), event.y()) && isOverStickyHeader(event.x(), event.y()) && activeStickyHeader != null) {
                onStickyHeaderClick.accept(activeStickyHeader.categoryKey());
                return true;
            }
            return super.mouseClicked(event, bl);
        }
    }
}
