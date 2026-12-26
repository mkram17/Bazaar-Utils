package com.github.mkram17.bazaarutils.utils.minecraft.components;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.mojang.serialization.Codec;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

@BazaarUtilsModule(phase = InitPhase.PRE_INIT)
public final class CustomDataComponents implements OnModuleInit {
    public static DataComponentType<String> CUSTOM_SIZE;
    public static DataComponentType<Boolean> SHOW_PRICE_CHART;
    public static DataComponentType<Boolean> SLOT_SELECTOR_LOCKED;

    @Override
    public void onModuleInit() {
        registerAll();
    }

    private static void registerAll() {
        CUSTOM_SIZE = register("custom_size", DataComponentType.<String>builder().persistent(Codec.STRING).build());
        SHOW_PRICE_CHART = register("has_price_chart", DataComponentType.<Boolean>builder().persistent(Codec.BOOL).build());
        SLOT_SELECTOR_LOCKED = register("slot_selector_locked", DataComponentType.<Boolean>builder().persistent(Codec.BOOL).build());
    }

    private static <T> @NotNull DataComponentType<T> register(@NotNull String id, @NotNull DataComponentType<T> type) {
        return Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE, Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, id), type);
    }
}
