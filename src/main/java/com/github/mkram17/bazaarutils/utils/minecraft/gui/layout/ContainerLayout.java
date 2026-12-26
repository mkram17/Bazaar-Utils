package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;

/**
 * Typed layout contract for a chest-backed container screen, declaring its static
 * {@link SlotSpec}s and dynamic {@link SlotRegion}s.
 */
public non-sealed interface ContainerLayout<T extends Enum<T> & ScreenType> extends ScreenLayout<T> {
    @NotNull List<SlotSpec> getSlots();

    default @NotNull List<SlotRegion> getRegions() {
        return List.of();
    }

    default @NotNull Optional<ItemInfo> resolve(@NotNull ScreenContext context, @NotNull SlotSpec spec) {
        if (!matches(context)) return Optional.empty();
        return containerOf(context).flatMap(spec::resolve);
    }

    /** Safely extracts the backing top {@link Container} from a chest {@link ScreenContext}. */
    static @NotNull Optional<Container> containerOf(@NotNull ScreenContext context) {
        return context.as(AbstractContainerScreen.class)
                .map(AbstractContainerScreen::getMenu)
                .filter(ChestMenu.class::isInstance)
                .map(menu -> ((ChestMenu) menu).getContainer());
    }
}
