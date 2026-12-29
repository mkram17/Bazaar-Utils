package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomSize;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemButton;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerController;
import lombok.Getter;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

public abstract class InputHelper<T> implements ItemButton {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(InputHelper.class);

    @Getter
    protected String name;

    @Getter
    @NotNull
    private transient Optional<T> state = Optional.empty();

    public InputHelper(@NotNull String name) {
        this.name = name;
    }

    @Override
    public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return state.isPresent() && ItemButton.super.appliesTo(stack, slot, context);
    }

    @Override
    public Optional<Component> nameOverride(ItemStack stack, @Nullable Slot slot) {
        return state.map(this::getButtonItemText);
    }

    @Override
    public Optional<DataComponentPatch> patchComponents(ItemStack stack, @Nullable Slot slot) {
        return state.map(state -> DataComponentPatch.builder()
                .set(CustomDataComponents.CUSTOM_SIZE, CustomSize.parse(getButtonItemStackSize(state)))
                .build());
    }

    @Override
    public Result onButtonClicked(@NotNull ContainerAction action) {
        if (state.isEmpty()) {
            LOG.warn("Cannot handle action for {}, state is empty.", name);

            return Result.CANCELLED;
        }

        PlayerController.playSound(this);

        handleAction(state.get(), action, this::resetState);

        return Result.CONSUMED;
    }

    public void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        if (!inCorrectScreen(event)) {
            resetState();

            return;
        }

        onStateReset();
        state = makeState(event);
    }

    public void resetState() {
        onStateReset();
        state = Optional.empty();
        retriggerModifier();
    }

    /**
     * The market action which this helper is operating on (to buy, to sell; instant, order).
     */
    protected abstract TransactionType getTransactionType();

    protected abstract Optional<T> makeState(@NotNull ContainerLoadedEvent event);

    protected abstract Component getButtonItemText(@NotNull T state);

    protected abstract String getButtonItemStackSize(@NotNull T state);

    protected abstract void handleAction(@NotNull T state, @NotNull ContainerAction action, @NotNull Runnable resetState);

    /** Hook invoked right before {@link #makeState} replaces state on a matching container reload. */
    protected void onStateReset() {}
}
