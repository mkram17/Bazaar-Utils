package com.github.mkram17.bazaarutils.commands.orders;

import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.OrdersCommands;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;

@Command(parent = OrdersCommands.class)
public final class ListOrdersCommand implements BazaarUtilsCommand {
    @Getter
    public final String commandName = "list";

    @Getter
    public final Component description = Component.literal("Lists all watched orders.").withStyle(ChatFormatting.GRAY);

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.executes(this::queryAll);
    }

    private int queryAll(@NotNull CommandContext<FabricClientCommandSource> context) {
        ProfileKey key = ProfileKey.requireProfile("ListOrdersCommand"); if (key == null) return 0;
        var storage = UserOrdersStorage.orders(key);

        if (storage.isEmpty()) {
            PlayerActionUtil.notifyAll("No orders loaded for the active profile.");

            return 1;
        }

        BazaarConversions.ensureLoaded();

        MutableComponent output = Component.literal("Tracked Orders (" + storage.size() + ")")
                .withStyle(ChatFormatting.GOLD);

        for (int i = 0; i < storage.size(); i++) {
            Order order = storage.get(i);
            String name = BazaarConversions.getProductIdToNameCache().getOrDefault(order.productId(), order.productId());

            var component = Component.literal("\n[" + i + "] " + name + " | " + order.side() + " | "
                            + order.price().describe() + " x" + order.originalAmount() + " | " + order.status().describe())
                    .withStyle(ChatFormatting.WHITE);

            output.append(component);

        }

        PlayerActionUtil.notifyAll(output);

        return 1;
    }
}