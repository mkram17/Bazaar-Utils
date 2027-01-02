package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.ItemsRepoFixture;
import com.github.mkram17.bazaarutils.utils.minecraft.item.groups.StateItemGroup;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("ItemRef")
class ItemRefTest {
    private static ItemStackTemplate diamondTemplate;
    private static ItemStackTemplate emeraldTemplate;
    private static ItemStackTemplate goldTemplate;
    private static ItemStackTemplate barrierTemplate;

    @RegisterExtension
    final ItemsRepoFixture itemsRepo = ItemsRepoFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
        diamondTemplate = new ItemStackTemplate(Items.DIAMOND);
        emeraldTemplate = new ItemStackTemplate(Items.EMERALD);
        goldTemplate = new ItemStackTemplate(Items.GOLD_INGOT);
        barrierTemplate = new ItemStackTemplate(Items.BARRIER);
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Direct references")
    class DirectRefs {
        @Test
        @DisplayName("resolves template and stack directly and ignores fallback")
        void resolvesDirectTemplateAndStack() {
            ItemRef fromTemplate = ItemRef.of(diamondTemplate);
            ItemRef fromStack = ItemRef.of(new ItemStack(Items.EMERALD));

            assertEquals(Optional.of(diamondTemplate), fromTemplate.resolveTemplate());
            assertEquals(Optional.of(diamondTemplate), fromTemplate.resolveTemplate(barrierTemplate));
            assertEquals(Items.DIAMOND, fromTemplate.resolveStack().orElseThrow().getItem());
            assertEquals(Items.EMERALD, fromStack.resolveStack().orElseThrow().getItem());
            itemsRepo.assertNoLookups();
        }

        @Test
        @DisplayName("rejects ItemStack.EMPTY via ItemStackTemplate.fromNonEmptyStack")
        void rejectsEmptyStack() {
            assertThrows(IllegalStateException.class, () -> ItemRef.of(ItemStack.EMPTY));
        }
    }

    @Nested
    @DisplayName("ById references")
    class ByIdRefs {
        @ParameterizedTest(name = "id=\"{0}\"")
        @ValueSource(strings = {" ", "\t"})
        @DisplayName("returns empty or fallback for null and blank IDs without querying ItemsRepo")
        @NullAndEmptySource
        void handlesNullAndBlankIds(String rawId) {
            ItemRef ref = ItemRef.of(() -> rawId);

            assertEquals(Optional.empty(), ref.resolveTemplate());
            assertEquals(Optional.of(barrierTemplate), ref.resolveTemplate(barrierTemplate));
            assertEquals(Optional.empty(), ref.resolveStack());
            itemsRepo.assertNoLookups();
        }

        @Test
        @DisplayName("resolves via ItemsRepo lazily, records lookup sequence, and falls back on cache miss")
        void resolvesLazilyAndFallsBackOnMiss() {
            AtomicReference<String> currentId = new AtomicReference<>("ENCHANTED_DIAMOND");
            ItemRef ref = ItemRef.of(currentId::get);
            itemsRepo.register("ENCHANTED_DIAMOND", diamondTemplate);

            assertEquals(Optional.of(diamondTemplate), ref.resolveTemplate(barrierTemplate));
            assertEquals(Items.DIAMOND, ref.resolveStack().orElseThrow().getItem());

            currentId.set("MISSING_ID");
            assertEquals(Optional.empty(), ref.resolveTemplate());
            assertEquals(Optional.of(barrierTemplate), ref.resolveTemplate(barrierTemplate));

            assertEquals(
                    List.of("ENCHANTED_DIAMOND", "ENCHANTED_DIAMOND", "MISSING_ID", "MISSING_ID"),
                    itemsRepo.resolveTemplateCalls()
            );
        }
    }

    @Nested
    @DisplayName("Stateful references")
    class StatefulRefs {
        @Test
        @DisplayName("maps matched items through the first matching StateItemGroup and passes unmatched items through")
        void mapsMatchedWithFirstGroupPrecedence() {
            AtomicBoolean active = new AtomicBoolean(true);
            StateItemGroup<Boolean> firstMatch = StateItemGroup.<Boolean>of(Set.of(Items.DIAMOND))
                    .on(true, emeraldTemplate)
                    .configured(false)
                    .build();
            StateItemGroup<Boolean> secondMatch = StateItemGroup.<Boolean>of(Set.of(Items.DIAMOND))
                    .on(true, goldTemplate)
                    .configured(false)
                    .build();

            ItemRef matchedRef = ItemRef.of(ItemRef.of(diamondTemplate), active::get, firstMatch, secondMatch);
            assertEquals(Optional.of(emeraldTemplate), matchedRef.resolveTemplate());

            active.set(false);
            assertEquals(Optional.of(diamondTemplate), matchedRef.resolveTemplate());

            ItemRef unmatchedRef = ItemRef.of(ItemRef.of(barrierTemplate), active::get, firstMatch, secondMatch);
            assertEquals(Optional.of(barrierTemplate), unmatchedRef.resolveTemplate());
        }

        @Test
        @DisplayName("uses fallback when no source is provided and returns empty when fallback is null")
        void usesFallbackWhenSourceAbsent() {
            StateItemGroup<Boolean> anyGroup = StateItemGroup.<Boolean>any()
                    .on(true, emeraldTemplate)
                    .configured(false)
                    .build();

            ItemRef sourceless = ItemRef.of(() -> true, anyGroup);
            assertEquals(Optional.empty(), sourceless.resolveTemplate());
            assertEquals(Optional.of(emeraldTemplate), sourceless.resolveTemplate(diamondTemplate));
        }

        @Test
        @DisplayName("resolves ById source inside Stateful and rejects nested Stateful sources")
        void resolvesByIdSourceAndRejectsNestedStateful() {
            StateItemGroup<Boolean> anyGroup = StateItemGroup.<Boolean>any()
                    .on(true, emeraldTemplate)
                    .build();

            itemsRepo.register("ENCHANTED_DIAMOND", diamondTemplate);
            ItemRef byIdStateful = ItemRef.of(ItemRef.of("ENCHANTED_DIAMOND"), () -> true, anyGroup);
            assertEquals(Optional.of(emeraldTemplate), byIdStateful.resolveTemplate());
            assertEquals(List.of("ENCHANTED_DIAMOND"), itemsRepo.resolveTemplateCalls());

            ItemRef inner = ItemRef.of(ItemRef.of(diamondTemplate), () -> true, anyGroup);
            ItemRef nested = ItemRef.of(inner, () -> true, anyGroup);
            assertThrows(IllegalStateException.class, nested::resolveTemplate);
        }
    }
}
