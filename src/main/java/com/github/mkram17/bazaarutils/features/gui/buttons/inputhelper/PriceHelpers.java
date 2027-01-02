package com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper;

import com.github.mkram17.bazaarutils.config.features.gui.ButtonsConfig;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.events.predicates.OnlyCurrentProfile;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.utils.bazaar.SignInputHelper;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ItemModifierSource;

import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.screen.ContainerCloseEvent;

import java.util.Collection;
import java.util.List;
import java.util.Set;

@NullMarked
@ItemModifierSource.Provider
public class PriceHelpers implements ItemModifierSource {
    private final GenerationKeyed.Counter generation = GenerationKeyed.counter();
    private List<SignInputHelper.TransactionCost> active = List.of();
    private boolean seenSnapshot;

    @Override
    public GenerationKeyed.Token getGeneration() {
        return generation.getGeneration();
    }

    @Override
    public Collection<? extends AbstractItemModifier> activeModifiers() {
        return active;
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen
    private void onContainerLoaded(ContainerLoadedEvent event) {
        List<SignInputHelper.TransactionCost> current = List.copyOf(ButtonsConfig.HelpersConfig.priceHelpers());
        for (SignInputHelper.TransactionCost helper : current) {
            helper.onContainerLoaded(event);
        }

        active = current;
        generation.bump();
    }

    @Subscription
    private void onContainerClose(ContainerCloseEvent event) {
        List<SignInputHelper.TransactionCost> previous = active;
        if (previous.isEmpty()) return;

        for (SignInputHelper.TransactionCost helper : previous) {
            helper.resetState();
        }

        active = List.of();
        generation.bump();
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onBazaarDataUpdate(BazaarDataUpdateEvent event) {
        Set<String> changed = event.getBookChangedProducts();
        if (active.isEmpty() || changed.isEmpty()) return;

        for (SignInputHelper.TransactionCost helper : active) {
            helper.getState()
                    .filter(state -> changed.contains(state.productInfo().getProductId()))
                    .ifPresent(ignored -> ItemModifiers.refresh(helper));
        }
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onApiSnapshot(ApiSnapshotEvent event) {
        if (seenSnapshot) return;
        seenSnapshot = true;

        for (SignInputHelper.TransactionCost helper : active) {
            ItemModifiers.refresh(helper);
        }
    }

    @Subscription
    @OnlyOnSkyBlock
    @OnlyCurrentProfile
    private void onUserOrder(UserOrderEvent event) {
        if (active.isEmpty()) return;

        String productId = event.getOrder().productId();
        for (SignInputHelper.TransactionCost helper : active) {
            helper.getState()
                    .filter(state -> state.productInfo().getProductId().equals(productId))
                    .ifPresent(ignored -> ItemModifiers.refresh(helper));
        }
    }
}
