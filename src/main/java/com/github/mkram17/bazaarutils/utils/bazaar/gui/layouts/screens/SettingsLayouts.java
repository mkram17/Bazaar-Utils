package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarInputProfile;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.BazaarContainerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotRegion;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import lombok.Getter;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * 1:1 layouts for Bazaar settings screens ({@code SETTINGS_PAGE}, {@code INSTASELL_IGNORE_LIST}).
 */
public final class SettingsLayouts {
    private SettingsLayouts() {}

    public static final class Main implements BazaarContainerLayout {
        public static final SlotSpec INSTASELL_IGNORE_LIST = BazaarContainerLayout.button(
                "INSTASELL_IGNORE_LIST",
                SlotAddress.fixed(11),
                query -> query.itemType(Items.DROPPER).withCustomName("Instasell Ignore List"));

        public static final SlotSpec SWITCH_VIEW_MODE = BazaarContainerLayout.button(
                "SWITCH_VIEW_MODE",
                SlotAddress.fixed(15),
                query -> query.itemType(Items.IRON_ORE, Items.GOLD_ORE)
                        .withCustomName("Advanced Mode", "Direct Mode"));

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

        public static final Main INSTANCE = new Main();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(INSTASELL_IGNORE_LIST, SWITCH_VIEW_MODE, GO_BACK, CLOSE);

        private Main() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.SETTINGS_PAGE;
        }
    }

    public static final class InstasellIgnoreList implements BazaarContainerLayout {
        public static final SlotRegion IGNORED_ITEMS_GRID = new SlotRegion(
                "IGNORED_ITEMS_GRID", 1, 7, 1, 1, true, BazaarInputProfile.STANDARD_BUTTON);

        public static final SlotSpec GO_BACK = BazaarContainerLayout.GO_BACK;
        public static final SlotSpec CLOSE = BazaarContainerLayout.CLOSE;

        public static final InstasellIgnoreList INSTANCE = new InstasellIgnoreList();

        @Getter
        private final @NotNull List<SlotSpec> slots = List.of(GO_BACK, CLOSE);

        @Getter
        private final @NotNull List<SlotRegion> regions = List.of(IGNORED_ITEMS_GRID);

        private InstasellIgnoreList() {}

        @Override
        public @NotNull BazaarScreenType getScreen() {
            return BazaarScreenType.INSTASELL_IGNORE_LIST;
        }
    }
}
