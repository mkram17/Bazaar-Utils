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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Optional;

@NullMarked
public abstract class InputHelper<T> implements ItemButton {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(InputHelper.class);

    @Getter
    protected String name;

    private transient Optional<T> state = Optional.empty();

    public InputHelper(String name) {
        this.name = name;
    }

    public Optional<T> getState() {
        return state;
    }

    @Override
    public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return getState().isPresent() && ItemButton.super.appliesTo(stack, slot, context);
    }

    @Override
    public Optional<Component> nameOverride(ItemStack stack, @Nullable Slot slot) {
        return getState().map(this::getButtonItemText);
    }

    @Override
    public Optional<DataComponentPatch> patchComponents(ItemStack stack, @Nullable Slot slot) {
        return getState().map(state -> DataComponentPatch.builder()
                .set(CustomDataComponents.CUSTOM_SIZE, CustomSize.parse(getButtonItemStackSize(state)))
                .build());
    }

    @Override
    public Result onButtonClicked(ContainerAction action) {
        Optional<T> current = getState();
        if (current.isEmpty()) {
            LOG.warn("Cannot handle action for {}, state is empty.", name);

            return Result.CANCELLED;
        }

        PlayerController.playSound(this);

        handleAction(current.get(), action, this::resetState);

        return Result.CONSUMED;
    }

    public void onContainerLoaded(ContainerLoadedEvent event) {
        setState(inCorrectScreen(event) ? makeState(event) : Optional.empty());
    }

    public void resetState() {
        setState(Optional.empty());
    }

    private void setState(Optional<T> next) {
        this.state = next;
        onStateChanged(next.orElse(null));
    }

    /**
     * The market action which this helper is operating on (to buy, to sell; instant, order).
     */
    protected abstract TransactionType getTransactionType();

    protected abstract Optional<T> makeState(ContainerLoadedEvent event);

    protected abstract Component getButtonItemText(T state);

    protected abstract String getButtonItemStackSize(T state);

    protected abstract void handleAction(T state, ContainerAction action, Runnable resetState);

    /** Hook invoked whenever {@link #getState()} transitions on container load or reset. */
    protected void onStateChanged(@Nullable T next) {}
}
