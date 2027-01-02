package com.github.mkram17.bazaarutils.commands.activity;

import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.data.stored.BazaarActivityStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.EnumArgument;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;

@NullMarked
@ActivityCommands.Subcommand
public final class ListActivityCommand implements ActivityCommands.Child {
    @Getter
    public final String commandName = "list";

    @Getter
    public final Component description = Component.literal("Lists stored activity records for the active profile.")
            .withStyle(ChatFormatting.GRAY);

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(
            LiteralArgumentBuilder<FabricClientCommandSource> base
    ) {
        return base
                .executes(context -> listRecords(null))
                .then(ClientCommands.argument(
                                "type",
                                EnumArgument.of(BazaarActivityRecord.Kind.CODEC, BazaarActivityRecord.Kind::values))
                        .executes(context -> listRecords(
                                EnumArgument.get(context, "type", BazaarActivityRecord.Kind.class))));
    }

    private int listRecords(BazaarActivityRecord.@Nullable Kind filter) {
        ProfileKey profileKey = ProfileKey.current().orElse(null);
        if (profileKey == null) {
            PlayerChat.warn("No active SkyBlock profile detected.");

            return 0;
        }

        List<BazaarActivityRecord> all = BazaarActivityStorage.all(profileKey);
        if (all.isEmpty()) {
            PlayerChat.info("No activity records stored for " + profileKey.profileName() + ".");

            return 0;
        }

        List<BazaarActivityRecord> filtered;
        if (filter == null) {
            filtered = all;
        } else {
            filtered = all.stream().filter(BazaarActivityRecord.ofKind(filter)).toList();
            if (filtered.isEmpty()) {
                PlayerChat.info("No activity records of type '" + filter.key() + "'.");

                return 0;
            }
        }

        PlayerChat.info(Component.literal("Activity records (%d total, %d shown):"
                .formatted(all.size(), filtered.size())).withStyle(ChatFormatting.GREEN));

        for (int index = 0; index < filtered.size(); index++) {
            PlayerChat.info(Component.literal("[%d] ".formatted(index))
                    .withStyle(ChatFormatting.GRAY)
                    .append(Component.literal(filtered.get(index).describe()).withStyle(ChatFormatting.WHITE)));
        }

        return 1;
    }
}
