package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerQuery;

import net.minecraft.world.Container;
import org.jspecify.annotations.NullMarked;

/**
 * Pure container-slot addressing rule decoupled from item filtering and screen ownership.
 */
@NullMarked
public sealed interface SlotAddress permits SlotAddress.Fixed, SlotAddress.FromEnd, SlotAddress.Range {
    boolean contains(int slotIndex, int containerSize);

    ContainerQuery query(Container container);

    static Fixed fixed(int index) {
        return new Fixed(index);
    }

    static FromEnd fromEnd(int offsetFromLast) {
        return new FromEnd(offsetFromLast);
    }

    static Range range(int minInclusive, int maxInclusive) {
        return new Range(minInclusive, maxInclusive);
    }

    record Fixed(int index) implements SlotAddress {
        @Override
        public boolean contains(int slotIndex, int containerSize) {
            return index >= 0 && index < containerSize && slotIndex == index;
        }

        @Override
        public ContainerQuery query(Container container) {
            return ContainerQuery.at(index);
        }
    }

    record FromEnd(int offsetFromLast) implements SlotAddress {
        public int resolveIndex(int containerSize) {
            return containerSize - 1 - offsetFromLast;
        }

        @Override
        public boolean contains(int slotIndex, int containerSize) {
            int resolved = resolveIndex(containerSize);

            return resolved >= 0 && resolved < containerSize && slotIndex == resolved;
        }

        @Override
        public ContainerQuery query(Container container) {
            return ContainerQuery.at(resolveIndex(container.getContainerSize()));
        }
    }

    record Range(int minInclusive, int maxInclusive) implements SlotAddress {
        public Range {
            if (minInclusive > maxInclusive) {
                throw new IllegalArgumentException(
                        "Range min (" + minInclusive + ") must be <= max (" + maxInclusive + ")");
            }
        }

        @Override
        public boolean contains(int slotIndex, int containerSize) {
            return slotIndex >= minInclusive
                    && slotIndex <= maxInclusive
                    && slotIndex >= 0
                    && slotIndex < containerSize;
        }

        @Override
        public ContainerQuery query(Container container) {
            return ContainerQuery.range(minInclusive, maxInclusive);
        }
    }
}
