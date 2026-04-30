package com.github.mkram17.bazaarutils.utils.bazaar.market;

import com.mojang.serialization.Codec;
import org.jetbrains.annotations.NotNull;

/**
 * Bazaar API price buckets used to quote the current market side.
 */
public enum PriceType {
    INSTABUY,
    INSTASELL;

    /**
     * Returns the opposite market side.
     */
    public @NotNull PriceType opposite(){
        return this == INSTABUY ? INSTASELL : INSTABUY;
    }

    /**
     * Checks whether this resolves to a {@link TransactionType}.
     */
    public boolean is(@NotNull TransactionType transactionType) {
        return this == transactionType.getPriceType();
    }

    public static final Codec<PriceType> CODEC = Codec.STRING.xmap(PriceType::valueOf, Enum::name);
}