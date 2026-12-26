package com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper;

import com.github.mkram17.bazaarutils.config.features.gui.ButtonsConfig;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.SignInputHelper;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.screen.ContainerCloseEvent;
import org.jetbrains.annotations.NotNull;

import java.util.List;

@Module
public class AmountHelpers extends BUListener {
    public AmountHelpers() {
        super();
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen
    private void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        helpers().forEach(helper -> {
            ItemModifiers.registerDynamic(helper);
            helper.onContainerLoaded(event);
        });
    }

    @Subscription
    private void onContainerClose(@NotNull ContainerCloseEvent event) {
        helpers().forEach(helper -> {
            helper.resetState();
            ItemModifiers.unregisterDynamic(helper);
        });
    }

    private static @NotNull List<SignInputHelper.TransactionAmount> helpers() {
        return ButtonsConfig.HelpersConfig.amountHelpers();
    }
}
