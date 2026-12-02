package com.github.mkram17.bazaarutils.commands.orders;

import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.OrdersCommands;
import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;
import java.util.OptionalDouble;

@Command(parent = OrdersCommands.class)
public final class QueryOutdatedCommand implements BazaarUtilsCommand {
    @Getter
    public final String commandName = "outdated";

    @Getter
    public final Component description = Component.literal("Lists all outdated orders.").withStyle(ChatFormatting.GRAY);

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.executes(this::queryOutdated);
    }

    private int queryOutdated(@NotNull CommandContext<FabricClientCommandSource> context) {
        ProfileKey key = ProfileKey.requireProfile("QueryOutdatedCommand"); if (key == null) return 0;
        var storage = UserOrdersStorage.orders(key);

        if (storage.isEmpty()) {
            PlayerActionUtil.notifyAll("No orders loaded for the active profile.");
            return 1;
        }

        MutableComponent output = Component.literal("Outbid Orders").withStyle(ChatFormatting.GOLD);
        int found = 0;
        for (Order order : storage) {
            if (!order.isOpen()) continue;

            Optional<PricingPosition> position = order.position(storage, InventoryConfig.ORDER_STATUS_SELF_OUTBID_TOGGLE);
            if (position.isEmpty() || position.get() != PricingPosition.OUTBID) continue;

            OptionalDouble price = PriceInfo.marketPrice(order.productId(), TransactionType.of(order.side(), TransactionType.Method.ORDER));
            if (price.isEmpty()) continue;

            found++;

            var component = Component.literal("\nOutbid: " + order.describe()
                            + " | Market Price: " + Describable.formatPrice(price.getAsDouble()))
                    .withStyle(ChatFormatting.WHITE);

            output.append(component);
        }

        if (found == 0) {
            PlayerActionUtil.notifyAll("No outbid orders found.");
        } else {
            PlayerActionUtil.notifyAll(output);
        }

        return 1;
    }
}
