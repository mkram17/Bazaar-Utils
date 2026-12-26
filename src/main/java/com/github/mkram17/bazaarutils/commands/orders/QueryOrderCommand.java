package com.github.mkram17.bazaarutils.commands.orders;

import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.OrdersCommands;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;

@Command(parent = OrdersCommands.class)
public final class QueryOrderCommand implements BazaarUtilsCommand {
    @Getter
    public final String commandName = "info";

    @Getter
    public final Component description = Component.literal("Prints info about an order by index.").withStyle(ChatFormatting.GRAY);

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.then(ClientCommands.argument("index", IntegerArgumentType.integer(0))
                .suggests(OrdersCommands.suggestOrderIndices())
                .executes(this::queryByIndex));
    }

    private int queryByIndex(@NotNull CommandContext<FabricClientCommandSource> context) {
        int index = IntegerArgumentType.getInteger(context, "index");

        ProfileKey key = ProfileKey.requireProfile("QueryOrderCommand");
        if (key == null) return 0;

        Optional<Order> order = OrdersCommands.orderAt(index, key);
        if (order.isEmpty()) return 0;

        PlayerChat.info(order.get().describe());

        return 1;
    }
}