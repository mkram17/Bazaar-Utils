package com.github.mkram17.bazaarutils.commands.developer;

import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.DeveloperCommands;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.IterableSuggestionProvider;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.LayeredSuggestionProvider;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Objects;

@Command(parent = DeveloperCommands.class)
public final class SelectDeveloperCommand implements BazaarUtilsCommand {

    @Getter
    public final String commandName = "select";

    @Getter
    public final Component description = Component.literal("Sets a BazaarUtils dev select entry.").withStyle(ChatFormatting.GRAY);

    @Override
    public boolean shouldRegister() {
        return DeveloperCommands.isEnabled();
    }

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.then(
                ClientCommands.argument("entry", DevEntryArgument.selects())
                        .then(ClientCommands.argument("value", StringArgumentType.greedyString())
                                .suggests((context, builder) -> {
                                    DebugSelect<?> select = DevEntryArgument.getSelect(context, "entry");
                                    String currentState = select.stateName();

                                    var stateSuggestions = IterableSuggestionProvider.of(
                                            select::states,
                                            state -> state,
                                            state -> state.equals(currentState)
                                                    ? Component.literal("current").withStyle(ChatFormatting.GREEN)
                                                    : null
                                    );
                                    var controlTokens = select.isNullable()
                                            ? List.of("reset", "null")
                                            : List.of("reset");
                                    var controlSuggestions = IterableSuggestionProvider.of(
                                            () -> controlTokens,
                                            token -> token,
                                            token -> "reset".equals(token)
                                                    ? Component.literal("Reset to default").withStyle(ChatFormatting.GRAY)
                                                    : Component.literal("Clear selection").withStyle(ChatFormatting.GRAY)
                                    );

                                    return LayeredSuggestionProvider.of(stateSuggestions, controlSuggestions)
                                            .getSuggestions(context, builder);
                                })
                                .executes(this::execute))
        );
    }

    private int execute(@NotNull CommandContext<FabricClientCommandSource> context) {
        DebugSelect<?> select = DevEntryArgument.getSelect(context, "entry");

        String rawValue = StringArgumentType.getString(context, "value").trim();
        String previous = Objects.requireNonNullElse(select.stateName(), "null");
        String normalized = DevEntryArgument.stripQuotes(rawValue);

        if ("reset".equalsIgnoreCase(normalized)) {
            select.reset();
        } else if (select.isNullable() && "null".equalsIgnoreCase(normalized)) {
            select.set(null);
        } else {
            String matched = DevEntryArgument.matchOption(select.states(), rawValue);
            if (matched == null) {
                PlayerChat.warn("Invalid value '" + rawValue + "' for " + select.getLocation()
                        + " (valid: " + String.join(", ", select.states()) + ", reset"
                        + (select.isNullable() ? ", null" : "") + ")");
                return 0;
            }
            select.setByName(matched);
        }

        String next = Objects.requireNonNullElse(select.stateName(), "null");

        var component = Component.literal("Changed value for ")
                .append(Component.literal(select.getLocation().toString()).withStyle(ChatFormatting.GOLD))
                .append(": ")
                .append(Component.literal(previous).withStyle(ChatFormatting.RED))
                .append(" -> ")
                .append(Component.literal(next).withStyle(ChatFormatting.GREEN));

        PlayerChat.info(component);

        return 1;
    }
}
