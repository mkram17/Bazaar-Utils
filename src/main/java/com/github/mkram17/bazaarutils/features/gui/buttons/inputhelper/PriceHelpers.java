package com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper;

import com.github.mkram17.bazaarutils.config.features.gui.ButtonsConfig;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.bazaar.SignInputHelper;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ItemModifierSource;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.screen.ContainerCloseEvent;

import java.util.Collection;
import java.util.List;

@ItemModifierSource.Provider
public class PriceHelpers implements ItemModifierSource {
    private final GenerationKeyed.Counter generation = GenerationKeyed.counter();
    private volatile List<SignInputHelper.TransactionCost> active = List.of();

    @Override
    public @NotNull GenerationKeyed.Token getGeneration() {
        return generation.getGeneration();
    }

    @Override
    public @NotNull Collection<? extends AbstractItemModifier> activeModifiers() {
        return active;
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen
    private void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        List<SignInputHelper.TransactionCost> current = List.copyOf(ButtonsConfig.HelpersConfig.priceHelpers());
        for (SignInputHelper.TransactionCost helper : current) {
            helper.onContainerLoaded(event);
        }
        active = current;
        generation.bump();
    }

    @Subscription
    private void onContainerClose(@NotNull ContainerCloseEvent event) {
        List<SignInputHelper.TransactionCost> previous = active;
        if (previous.isEmpty()) return;

        for (SignInputHelper.TransactionCost helper : previous) {
            helper.resetState();
        }
        active = List.of();
        generation.bump();
    }
}
