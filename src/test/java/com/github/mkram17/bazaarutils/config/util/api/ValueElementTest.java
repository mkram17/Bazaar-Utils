package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.config.util.api.annotations.ContainerSlot;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ItemTag;
import com.github.mkram17.bazaarutils.config.util.api.annotations.SoundTag;

import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigFieldBackedValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

@Tag("unit")
@DisplayName("ValueElement wrappers")
class ValueElementTest {

    @Test
    @DisplayName("ItemElement.wrap reads @ItemTag directly from field-backed STRING entries and rejects others")
    void wrapsItemElement() throws Exception {
        ResourcefulConfigFieldBackedValueEntry tagged = fieldEntry(Fixtures.class.getDeclaredField("taggedItem"), EntryType.STRING);
        ItemElement item = ItemElement.wrap(elementOf(tagged));
        assertNotNull(item);
        assertSame(tagged, item.valueEntry());
        assertEquals("bazaar", item.tag());

        ResourcefulConfigFieldBackedValueEntry untagged = fieldEntry(Fixtures.class.getDeclaredField("plainString"), EntryType.STRING);
        ItemElement defaultItem = ItemElement.wrap(elementOf(untagged));
        assertNotNull(defaultItem);
        assertEquals("", defaultItem.tag());

        ResourcefulConfigFieldBackedValueEntry wrongType = fieldEntry(Fixtures.class.getDeclaredField("slotField"), EntryType.INTEGER);
        assertNull(ItemElement.wrap(elementOf(wrongType)));
        assertNull(ItemElement.wrap(elementOf(Mockito.mock(ResourcefulConfigEntry.class))));
    }

    @Test
    @DisplayName("SlotElement.wrap requires @ContainerSlot on field-backed INTEGER entries")
    void wrapsSlotElement() throws Exception {
        ResourcefulConfigFieldBackedValueEntry slotEntry = fieldEntry(Fixtures.class.getDeclaredField("slotField"), EntryType.INTEGER);
        SlotElement slot = SlotElement.wrap(elementOf(slotEntry));
        assertNotNull(slot);
        assertSame(slotEntry, slot.valueEntry());
        assertEquals(4, slot.rows());
        assertEquals(9, slot.cols());
        assertEquals(36, slot.totalSlots());

        ResourcefulConfigFieldBackedValueEntry unannotated = fieldEntry(Fixtures.class.getDeclaredField("plainInt"), EntryType.INTEGER);
        assertNull(SlotElement.wrap(elementOf(unannotated)));

        ResourcefulConfigFieldBackedValueEntry wrongType = fieldEntry(Fixtures.class.getDeclaredField("taggedItem"), EntryType.STRING);
        assertNull(SlotElement.wrap(elementOf(wrongType)));
    }

    @Test
    @DisplayName("SoundElement.wrap reads @SoundTag from field-backed STRING entries and rejects wrong types")
    void wrapsSoundElement() throws Exception {
        ResourcefulConfigFieldBackedValueEntry tagged = fieldEntry(Fixtures.class.getDeclaredField("taggedSound"), EntryType.STRING);
        SoundElement sound = SoundElement.wrap(elementOf(tagged));
        assertNotNull(sound);
        assertSame(tagged, sound.valueEntry());
        assertNotNull(sound.filter());

        ResourcefulConfigFieldBackedValueEntry untagged = fieldEntry(Fixtures.class.getDeclaredField("plainString"), EntryType.STRING);
        assertNotNull(SoundElement.wrap(elementOf(untagged)));

        ResourcefulConfigFieldBackedValueEntry wrongType = fieldEntry(Fixtures.class.getDeclaredField("slotField"), EntryType.INTEGER);
        assertNull(SoundElement.wrap(elementOf(wrongType)));
    }

    private static ResourcefulConfigFieldBackedValueEntry fieldEntry(Field field, EntryType type) {
        ResourcefulConfigFieldBackedValueEntry entry = Mockito.mock(ResourcefulConfigFieldBackedValueEntry.class);
        Mockito.when(entry.field()).thenReturn(field);
        Mockito.when(entry.type()).thenReturn(type);

        return entry;
    }

    private static ResourcefulConfigEntryElement elementOf(ResourcefulConfigEntry entry) {
        ResourcefulConfigEntryElement element = Mockito.mock(ResourcefulConfigEntryElement.class);
        Mockito.when(element.entry()).thenReturn(entry);

        return element;
    }

    private static final class Fixtures {
        @ItemTag("bazaar")
        String taggedItem = "";

        @ContainerSlot(rows = 4, cols = 9)
        int slotField = 0;

        @SoundTag("ui")
        String taggedSound = "";

        String plainString = "";

        int plainInt = 0;
    }
}
