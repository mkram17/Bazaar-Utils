package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.function.Predicate;

/**
 * Rectangular grid region inside a standard 9-column chest container.
 *
 * <p>When {@code tailRelativeEndRow} is {@code true}, {@code endRowInclusive} specifies how many
 * rows are excluded from the bottom of the container (e.g. {@code 1} excludes the bottom border row
 * regardless of whether the chest has 3, 4, 5, or 6 rows).
 */
public record SlotRegion(
        @NotNull String name,
        int startCol,
        int endColInclusive,
        int startRow,
        int endRowInclusive,
        boolean tailRelativeEndRow,
        @NotNull Predicate<ContainerAction> acceptedInputs
) implements InteractiveTarget {

    public static final int ROW_STRIDE = 9;

    public SlotRegion {
        if (startCol < 0 || endColInclusive > 8 || startCol > endColInclusive) {
            throw new IllegalArgumentException(
                    "Invalid column bounds [" + startCol + ", " + endColInclusive + "]");
        }
        if (startRow < 0) {
            throw new IllegalArgumentException("startRow must be >= 0: " + startRow);
        }
        if (tailRelativeEndRow) {
            if (endRowInclusive < 0) {
                throw new IllegalArgumentException("tail-relative endRow offset must be >= 0: " + endRowInclusive);
            }
        } else if (endRowInclusive < startRow) {
            throw new IllegalArgumentException(
                    "endRowInclusive (" + endRowInclusive + ") must be >= startRow (" + startRow + ")");
        }
    }

    @Override
    public boolean contains(int containerSlot, int containerSize) {
        if (containerSlot < 0 || containerSlot >= containerSize) return false;
        int row = containerSlot / ROW_STRIDE;
        int col = containerSlot % ROW_STRIDE;
        return row >= startRow
                && row <= effectiveEndRow(containerSize)
                && col >= startCol
                && col <= endColInclusive;
    }

    @Override
    public boolean matches(@NotNull ContainerInteraction interaction) {
        if (!interaction.zone().isTopContainer() || interaction.slot() == null) return false;
        int containerSlot = interaction.slot().getContainerSlot();
        int containerSize = interaction.slot().container.getContainerSize();
        return contains(containerSlot, containerSize) && !interaction.item().isEmpty();
    }

    public int cols() {
        return endColInclusive - startCol + 1;
    }

    public int effectiveEndRow(int containerSize) {
        int totalRows = containerSize / ROW_STRIDE;
        return tailRelativeEndRow ? totalRows - 1 - endRowInclusive : endRowInclusive;
    }

    public int toScreenSlot(int logicalIndex) {
        if (logicalIndex < 0) {
            throw new IllegalArgumentException("logicalIndex must be >= 0: " + logicalIndex);
        }
        int width = cols();
        int row = startRow + (logicalIndex / width);
        int col = startCol + (logicalIndex % width);
        return row * ROW_STRIDE + col;
    }

    public @NotNull OptionalInt toLogicalIndex(int containerSlot, int containerSize) {
        if (!contains(containerSlot, containerSize)) return OptionalInt.empty();
        int row = containerSlot / ROW_STRIDE;
        int col = containerSlot % ROW_STRIDE;
        return OptionalInt.of((row - startRow) * cols() + (col - startCol));
    }

    public @NotNull List<ItemInfo> items(@NotNull Container container) {
        int containerSize = container.getContainerSize();
        int endRow = effectiveEndRow(containerSize);
        if (endRow < startRow) return List.of();

        List<ItemInfo> out = new ArrayList<>();
        for (int row = startRow; row <= endRow; row++) {
            for (int col = startCol; col <= endColInclusive; col++) {
                int slot = row * ROW_STRIDE + col;
                if (slot < 0 || slot >= containerSize) continue;
                ItemStack stack = container.getItem(slot);
                if (!stack.isEmpty()) {
                    out.add(new ItemInfo(slot, stack));
                }
            }
        }
        return out;
    }
}
