package com.github.mkram17.bazaarutils.commands.developer;

import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.DeveloperCommands;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugMultiSelect;

import java.util.List;

@Command(parent = DeveloperCommands.class)
public final class MultiSelectDeveloperCommand implements BazaarUtilsCommand {

    @Getter
    public final String commandName = "multiselect";

    @Getter
    public final Component description = Component.literal("Updates a BazaarUtils dev multiselect entry.").withStyle(ChatFormatting.GRAY);

    @Override
    public boolean shouldRegister() {
        return DeveloperCommands.isEnabled();
    }

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.then(
                ClientCommands.argument("entry", DevEntryArgument.multiSelects())
                        .then(ClientCommands.literal("toggle")
                                .then(ClientCommands.argument("item", StringArgumentType.greedyString())
                                        .suggests((context, builder) -> {
                                            DebugMultiSelect<?> multi = context.getArgument("entry", DebugMultiSelect.class);

                                            return DevEntryArgument.suggestOptions(multi.states(), builder);
                                        })
                                        .executes(this::toggleItem)))
                        .then(ClientCommands.literal("clear").executes(this::clearItems))
                        .then(ClientCommands.literal("reset").executes(this::resetItems))
        );
    }

    private int toggleItem(CommandContext<FabricClientCommandSource> context) {
        DebugMultiSelect<?> multi = context.getArgument("entry", DebugMultiSelect.class);

        String rawItem = StringArgumentType.getString(context, "item");
        String matched = DevEntryArgument.matchOption(multi.states(), rawItem);
        if (matched == null) {
            PlayerChat.warn("Invalid item '" + rawItem + "' for " + multi.getLocation()
                    + " (valid: " + String.join(", ", multi.states()) + ")");

            return 0;
        }

        multi.toggleByName(matched);

        boolean selected = multi.isSelectedByName(matched);

        var component = Component.literal("Toggled ")
                .append(Component.literal(matched).withStyle(ChatFormatting.YELLOW))
                .append(" in ")
                .append(Component.literal(multi.getLocation().toString()).withStyle(ChatFormatting.GOLD))
                .append(": ")
                .append(selected
                        ? Component.literal("Added").withStyle(ChatFormatting.GREEN)
                        : Component.literal("Removed").withStyle(ChatFormatting.RED))
                .append(" (Now: [" + multi.serialized() + "])");

        PlayerChat.info(component);

        return 1;
    }

    private int clearItems(CommandContext<FabricClientCommandSource> context) {
        DebugMultiSelect<?> multi = context.getArgument("entry", DebugMultiSelect.class);

        multi.set(List.of());

        var component = Component.literal("Cleared selections for ")
                .append(Component.literal(multi.getLocation().toString()).withStyle(ChatFormatting.GOLD));

        PlayerChat.info(component);

        return 1;
    }

    private int resetItems(CommandContext<FabricClientCommandSource> context) {
        DebugMultiSelect<?> multi = context.getArgument("entry", DebugMultiSelect.class);

        multi.reset();

        var component = Component.literal("Reset ")
                .append(Component.literal(multi.getLocation().toString()).withStyle(ChatFormatting.GOLD))
                .append(" to default: [" + multi.serialized() + "]");

        PlayerChat.info(component);

        return 1;
    }
}
