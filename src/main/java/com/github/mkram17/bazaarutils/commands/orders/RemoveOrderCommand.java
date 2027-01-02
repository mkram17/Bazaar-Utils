package com.github.mkram17.bazaarutils.commands.orders;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.Command;
import com.github.mkram17.bazaarutils.commands.OrdersCommands;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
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
import org.jspecify.annotations.NullMarked;

import java.util.Optional;

@NullMarked
@Command(parent = OrdersCommands.class)
public final class RemoveOrderCommand implements BazaarUtilsCommand {

    @Getter
    public final String commandName = "remove";

    @Getter
    public final Component description = Component.literal("Removes an order by index.").withStyle(ChatFormatting.GRAY);

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.then(ClientCommands.argument("index", IntegerArgumentType.integer(0))
                .suggests(OrdersCommands.suggestOrderIndices())
                .executes(this::removeByIndex));
    }

    private int removeByIndex(CommandContext<FabricClientCommandSource> context) {
        int index = IntegerArgumentType.getInteger(context, "index");

        ProfileKey key = ProfileKey.requireProfile("RemoveOrderCommand");
        if (key == null) return 0;

        Optional<Order> order = OrdersCommands.orderAt(index, key);
        if (order.isEmpty()) return 0;

        Order target = order.get();
        BazaarDataOrigin origin = new BazaarDataOrigin.OrderCancelled(System.currentTimeMillis());

        UserOrdersStorage.apply(key, UserOrdersStorage.StorageOp.cancel(target, origin)
                        .then(UserOrdersStorage.StorageOp.reindexIfOffsets(target, null)));

        if (target.isActionable()) {
            new UserOrderEvent.Cancelled(target.cancelled(origin), key).post(BazaarUtils.EVENT_BUS);
        }

        PlayerChat.info("Removed " + target.describe());

        return 1;
    }
}
