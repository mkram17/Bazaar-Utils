package com.github.mkram17.bazaarutils.utils.minecraft.commands;

import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceTypeCodec;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("EnumArgument")
class EnumArgumentTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @Test
    @DisplayName("parses canonical and uppercase serialized names and rejects unknown values")
    void parsesSerializedNames() throws CommandSyntaxException {
        EnumArgument<BazaarActivityRecord.Kind> kindArg =
                EnumArgument.of(BazaarActivityRecord.Kind.CODEC, BazaarActivityRecord.Kind::values);

        assertEquals(BazaarActivityRecord.Kind.BUY_ORDER, kindArg.parse(new StringReader("buy_order")));
        assertEquals(BazaarActivityRecord.Kind.INSTANT_SELL, kindArg.parse(new StringReader("INSTANT_SELL")));
        assertThrows(CommandSyntaxException.class, () -> kindArg.parse(new StringReader("unknown_kind")));

        EnumArgument<PriceType> priceTypeArg = EnumArgument.of(
                PriceTypeCodec.CODEC,
                PriceType::values,
                type -> Component.literal(type == PriceType.INSTABUY ? "buy side" : "sell side")
        );
        assertEquals(PriceType.INSTABUY, priceTypeArg.parse(new StringReader("instabuy")));
        assertEquals(PriceType.INSTASELL, priceTypeArg.parse(new StringReader("INSTASELL")));
    }

    @Test
    @DisplayName("suggests serialized names with optional tooltips")
    void suggestsSerializedNamesWithTooltips() {
        EnumArgument<PriceType> priceTypeArg = EnumArgument.of(
                PriceTypeCodec.CODEC,
                PriceType::values,
                type -> Component.literal(type == PriceType.INSTABUY ? "buy side" : "sell side")
        );

        List<Suggestion> suggestions = priceTypeArg
                .listSuggestions(null, new SuggestionsBuilder("insta", 0))
                .join()
                .getList();
        assertEquals(List.of("instabuy", "instasell"), suggestions.stream().map(Suggestion::getText).toList());
        assertEquals("buy side", suggestions.getFirst().getTooltip().getString());
        assertEquals("sell side", suggestions.getLast().getTooltip().getString());
    }
}
