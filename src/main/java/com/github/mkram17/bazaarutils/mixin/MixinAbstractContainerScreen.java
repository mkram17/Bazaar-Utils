// MixinHandledScreen.java
package com.github.mkram17.bazaarutils.mixin;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

//used for SlotClickEvent, register keybinds in chests, block slot clicks
@Mixin(value = AbstractContainerScreen.class, priority = 999)
public abstract class MixinAbstractContainerScreen extends Screen {
	@Unique
	private boolean bazaarutils$inDoubleClickBurst = false;

	protected MixinAbstractContainerScreen(@NotNull Component title) {
		super(title);
	}

	@WrapOperation(
			method = "mouseReleased(Lnet/minecraft/client/input/MouseButtonEvent;)Z",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/gui/screens/inventory/AbstractContainerScreen;slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V",
					ordinal = 0
			)
	)
	private void onShiftDoubleClickBurst(
			@NotNull AbstractContainerScreen<?> instance,
			@NotNull Slot slot,
			int slotId,
			int button,
			@NotNull ContainerInput actionType,
			@NotNull Operation<Void> original) {
		this.bazaarutils$inDoubleClickBurst = true;
		try {
			original.call(instance, slot, slotId, button, actionType);
		} finally {
			this.bazaarutils$inDoubleClickBurst = false;
		}
	}

	// SkyblockAPI's SlotClickEvent is mouse-only (posted from ScreenMouseClickEvent against the
	// hovered slot). slotClicked is the single vanilla chokepoint every interaction path routes
	// through — mouse clicks, number-key hotbar swaps, the drop key, double-click — so posting the
	// cancellable SlotInteractionEvent here keeps the insta-sell / sell-sacks safety gate covering
	// keyboard-driven sells, which the mouse-only event silently missed.
	@Inject(method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V", at = @At("HEAD"), cancellable = true)
	private void onSlotClicked_RestrictionGate(@Nullable Slot slot, int slotId, int button, @NotNull ContainerInput actionType, @NotNull CallbackInfo ci) {
		if (slot == null) return;

		AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) (Object) this;
		if (new SlotInteractionEvent(screen, slot, slotId, button, actionType, this.bazaarutils$inDoubleClickBurst).post(BazaarUtils.EVENT_BUS)) {
			ci.cancel();
		}
	}
}
