package com.github.mkram17.bazaarutils.config.util.client.components.options.types;

import com.github.mkram17.bazaarutils.config.util.client.components.options.AbstractSelectorOverlay;
import com.github.mkram17.bazaarutils.config.util.client.components.options.SelectorOptionWidget;
import com.github.mkram17.bazaarutils.config.util.client.components.options.types.selector.ContainerCell;
import com.github.mkram17.bazaarutils.config.util.client.components.options.types.selector.ItemCell;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemsRepo;

import com.teamresourceful.resourcefulconfig.client.UIConstants;
import com.teamresourceful.resourcefulconfig.client.components.ModSprites;
import com.teamresourceful.resourcefulconfig.client.components.base.ContainerWidget;
import com.teamresourceful.resourcefulconfig.client.components.base.ListWidget;
import com.teamresourceful.resourcefulconfig.client.components.options.text.TextBox;
import com.teamresourceful.resourcefulconfig.client.utils.ListenableState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

@NullMarked
public class ItemOptionWidget extends SelectorOptionWidget {
    protected static final Component SEARCH = Component.translatable("bazaarutils.ui.selector.search");
    protected static final Component NO_RESULTS = Component.translatable("bazaarutils.ui.selector.no_results");

    private final List<ItemStackTemplate> items;
    private final Supplier<String> getter;
    private final Consumer<String> setter;

    private @Nullable String lastResolvedId;
    private @Nullable ItemStackTemplate lastResolvedTemplate;
    private @Nullable ItemStack lastResolvedStack;

    public ItemOptionWidget(
            List<ItemStackTemplate> items,
            Supplier<String> getter,
            Consumer<String> setter
    ) {
        super(ModSprites.BUTTON, SELECT);
        this.items = items;
        this.getter = getter;
        this.setter = setter;
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractContents(graphics, mouseX, mouseY, delta);

        String id = getter.get();
        if (!Objects.equals(id, lastResolvedId)) {
            lastResolvedId = id;
            lastResolvedTemplate = ItemsRepo.resolveTemplate(id);
            lastResolvedStack = null;
        }

        if (lastResolvedTemplate != null && lastResolvedTemplate.item().areComponentsBound()) {
            if (lastResolvedStack == null) {
                lastResolvedStack = lastResolvedTemplate.create();
            }

            if (!lastResolvedStack.isEmpty()) {
                graphics.item(lastResolvedStack, getX(), getY());
                return;
            }
        }

        graphics.blitSprite(
                RenderPipelines.GUI_TEXTURED,
                ModSprites.EDIT,
                getX() + this.padding, getY() + this.padding,
                getWidth() - this.padding * 2, getHeight() - this.padding * 2
        );
    }

    @Override
    public void onPress(InputWithModifiers modifiers) {
        Minecraft.getInstance().gui.setScreen(new ItemSelector(this));
    }

    public static class ItemSelector extends AbstractSelectorOverlay {
        private static final int PADDING = 4;
        private static final int SPACING = 2;
        private static final int SCROLLBAR_RESERVE = 6;

        private static final int GRID_COLS = 8;
        private static final int MAX_ROWS = 5;

        private static final int SEARCH_HEIGHT = 14;
        private static final int LIST_HEIGHT = MAX_ROWS * ContainerCell.CELL_SIZE;
        private static final int OVERLAY_WIDTH = GRID_COLS * ContainerCell.CELL_SIZE + SCROLLBAR_RESERVE + PADDING * 2;

        private final ItemOptionWidget source;
        private final Consumer<String> setter;

        private final List<ItemStackTemplate> allItems;
        private List<ItemStackTemplate> filteredItems;

        private @Nullable TextBox searchBox;
        private @Nullable ItemGridListWidget gridList;

        public ItemSelector(ItemOptionWidget source) {
            this.source = source;
            this.setter = source.setter;
            this.allItems = source.items;
            this.filteredItems = new ArrayList<>(allItems);
        }

        private int overlayHeight() {
            return PADDING * 2 + SEARCH_HEIGHT + SPACING + LIST_HEIGHT;
        }

        private void populateGrid() {
            ItemGridListWidget list = this.gridList;
            if (list == null) return;

            list.clear();

            for (int start = 0; start < filteredItems.size(); start += GRID_COLS) {
                int end = Math.min(start + GRID_COLS, filteredItems.size());
                List<ItemStackTemplate> rowTemplates = filteredItems.subList(start, end);
                list.add(new ItemGridRow(
                        rowTemplates,
                        list,
                        selected -> {
                            this.setter.accept(ItemsRepo.identify(selected));
                            onClose();
                        }
                ));
            }

            list.resetScroll();
        }

        private void applySearch(String query) {
            String normalizedQuery = query.toLowerCase(Locale.ROOT).trim();

            filteredItems = allItems.stream().filter(template -> {
                if (normalizedQuery.isEmpty()) return true;

                String name = ItemsRepo.displayName(template).getString().toLowerCase(Locale.ROOT);
                String key = ItemsRepo.identify(template).toLowerCase(Locale.ROOT);

                return name.contains(normalizedQuery) || key.contains(normalizedQuery);
            }).toList();

            populateGrid();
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

            ListenableState<String> searchState = ListenableState.of("");
            searchState.registerListener(this::applySearch);

            this.searchBox = new TextBox(ow - PADDING * 2, SEARCH_HEIGHT, searchState) {
                @Override
                public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, ModSprites.BUTTON, getX(), getY(), getWidth(), getHeight());
                    super.extractWidgetRenderState(graphics, mouseX, mouseY, delta);
                }
            };
            this.searchBox.setPosition(ox + PADDING, oy + PADDING);
            this.searchBox.setPlaceholder(SEARCH.getString(), UIConstants.TEXT_PARAGRAPH);
            addRenderableWidget(this.searchBox);

            this.gridList = addRenderableWidget(new ItemGridListWidget(
                    ox + PADDING,
                    oy + PADDING + SEARCH_HEIGHT + SPACING,
                    ow - PADDING * 2,
                    LIST_HEIGHT
            ));

            populateGrid();
        }

        @Override
        public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractBackground(graphics, mouseX, mouseY, delta);

            if (filteredItems.isEmpty()) {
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
    }

    private static final class ItemGridListWidget extends ListWidget {
        public ItemGridListWidget(int x, int y, int width, int height) {
            super(x, y, width, height);
        }

        public boolean isRowVisible(int rowY, int rowHeight) {
            return rowY + rowHeight > getY() && rowY < getY() + getHeight();
        }

        public void resetScroll() {
            updateLastHeight();
            if (this.items.isEmpty()) return;
            int currentScroll = Math.max(0, (getY() + 1) - this.items.getFirst().getY());
            if (currentScroll > 0) {
                super.mouseScrolled(0, 0, 0, currentScroll / 10.0);
                updateLastHeight();
            }
        }
    }

    private static final class ItemGridRow extends ContainerWidget implements ListWidget.Item {
        private final ItemGridListWidget parentList;
        private final List<ItemCell> cells;

        public ItemGridRow(
                List<ItemStackTemplate> templates,
                ItemGridListWidget parentList,
                Consumer<ItemStackTemplate> onSelect
        ) {
            super(0, 0, templates.size() * ContainerCell.CELL_SIZE, ContainerCell.CELL_SIZE);
            this.parentList = parentList;
            this.cells = new ArrayList<>(templates.size());

            for (int col = 0; col < templates.size(); col++) {
                ItemCell cell = new ItemCell(col * ContainerCell.CELL_SIZE, 0, templates.get(col), onSelect);
                this.cells.add(cell);
                addRenderableWidget(cell);
            }
        }

        @Override
        protected void positionUpdated() {
            for (int col = 0; col < cells.size(); col++) {
                cells.get(col).setPosition(getX() + col * ContainerCell.CELL_SIZE, getY());
            }
        }

        @Override
        public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks) {
            if (!parentList.isRowVisible(getY(), getHeight())) return;
            int effectiveMouseX = parentList.isMouseOver(mouseX, mouseY) ? mouseX : -1;
            int effectiveMouseY = parentList.isMouseOver(mouseX, mouseY) ? mouseY : -1;
            super.extractWidgetRenderState(graphics, effectiveMouseX, effectiveMouseY, partialTicks);
        }

        @Override
        public void setItemWidth(int width) {
            setWidth(width);
        }
    }
}
