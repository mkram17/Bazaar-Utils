package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.CommandSuggestionProvider;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

@Command
public final class OrdersCommands implements BazaarUtilsCommand {

    @Getter
    public final String commandName = "orders";

    @Getter
    public final Component description = Component.literal("Commands to interact with orders structures & storages.").withStyle(ChatFormatting.GRAY);

    /**
     * Resolves a tracked order by its list index, notifying the player and returning empty when the
     * index is out of range instead of throwing an {@link IndexOutOfBoundsException}.
     */
    public static @NotNull Optional<Order> orderAt(int index, @NotNull ProfileKey key) {
        List<Order> orders = UserOrdersStorage.orders(key);

        if (index < 0 || index >= orders.size()) {
            PlayerChat.warn("Invalid order index " + index + " — you have " + orders.size() + " tracked order(s).");

            return Optional.empty();
        }

        return Optional.of(orders.get(index));
    }

    public static @NotNull CommandSuggestionProvider suggestOrderIndices() {
        return new CommandSuggestionProvider() {
            @Override
            public CompletableFuture<Suggestions> getSuggestions(CommandContext<FabricClientCommandSource> context, SuggestionsBuilder builder) {
                String remaining = normalizedRemaining(builder);

                ProfileKey.current().ifPresent(key -> {
                    List<Order> orders = UserOrdersStorage.orders(key);

                    for (int index = 0; index < orders.size(); index++) {
                        Order order = orders.get(index);

                        String indexToken = Integer.toString(index);
                        if (!matches(remaining, indexToken)) continue;

                        String tooltip = "%s %s (%s/%dx @ %s — %s)".formatted(
                                order.side(),
                                order.productId(),
                                order.progress().describe(),
                                order.originalAmount(),
                                order.price().describe(),
                                order.status().describe()
                        );

                        suggest(builder, indexToken, Component.literal(tooltip).withStyle(ChatFormatting.GRAY));
                    }
                });

                return builder.buildFuture();
            }
        };
    }

    @Override
    public boolean shouldRegister() {
        return DeveloperCommands.isEnabled();
    }
}
