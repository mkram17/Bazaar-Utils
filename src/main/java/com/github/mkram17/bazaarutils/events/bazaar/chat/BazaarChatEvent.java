package com.github.mkram17.bazaarutils.events.bazaar.chat;

import lombok.Getter;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

import java.util.Optional;

/**
 * Base class for raw Hypixel Bazaar chat events carrying literal values captured by regex.
 *
 * <p>No product ID resolution, tax arithmetic, price derivation, or order matching is
 * applied at this layer. Concrete domain families live in subpackages:
 * {@code chat.order} ({@link com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent},
 * {@link com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent},
 * {@link com.github.mkram17.bazaarutils.events.bazaar.chat.order.FlipAllowedUnitPriceEvent})
 * and {@code chat.market}
 * ({@link com.github.mkram17.bazaarutils.events.bazaar.chat.market.InstantDealChatEvent}).
 */
public abstract class BazaarChatEvent extends SkyBlockEvent {
    /**
     * Wall-clock epoch milliseconds at which this message was received by the chat handler.
     * Used as the {@link com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin} timestamp
     * for the book mutation and storage write produced by the consuming data source.
     */
    @Getter
    public final long receivedAt;

    private @Nullable Component component;
    private boolean chatSuppressed;

    protected BazaarChatEvent(long receivedAt) {
        this.receivedAt = receivedAt;
    }

    /**
     * The original Minecraft chat {@link Component} that produced this event, if dispatched from
     * live chat (empty when parsed headlessly via {@link BazaarChatHandler#parse(String, long)}).
     */
    public @NotNull Optional<Component> component() {
        return Optional.ofNullable(component);
    }

    /**
     * Requests that {@link BazaarChatHandler} cancel the originating chat event after all
     * {@link BazaarChatEvent} listeners finish running, suppressing Hypixel's default chat line
     * without cancelling downstream data-layer listeners on this event.
     */
    public void suppressChat() {
        this.chatSuppressed = true;
    }

    void attachComponent(@NotNull Component component) {
        this.component = component;
    }

    boolean isChatSuppressed() {
        return chatSuppressed;
    }
}
