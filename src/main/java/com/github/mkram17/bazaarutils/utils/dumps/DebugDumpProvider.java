package com.github.mkram17.bazaarutils.utils.dumps;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;
import java.util.function.Supplier;

public interface DebugDumpProvider {
    @NotNull DebugDumpTopic topic();

    default boolean includeInBundle() {
        return true;
    }

    default boolean isGroupDefault() {
        return false;
    }

    default int bundleOrder() {
        return 100;
    }

    default void configureCommand(@NotNull LiteralArgumentBuilder<FabricClientCommandSource> node) {
        node.executes(context -> {
            build().withSourceKey(topic().key()).send();

            return 1;
        });
    }

    @NotNull DebugDumpBuilder.RootDump build();

    /** A bundled provider for {@code topic} that sends {@code builder}'s dump when its command runs. */
    static @NotNull DebugDumpProvider of(
            @NotNull DebugDumpTopic topic,
            int bundleOrder,
            @NotNull Supplier<DebugDumpBuilder.RootDump> builder
    ) {
        return of(topic, true, false, bundleOrder, builder, null);
    }

    static @NotNull DebugDumpProvider ofGroupDefault(
            @NotNull DebugDumpTopic topic,
            int bundleOrder,
            @NotNull Supplier<DebugDumpBuilder.RootDump> builder
    ) {
        return of(topic, true, true, bundleOrder, builder, null);
    }

    /**
     * A provider for {@code topic}. A {@code null} {@code commandConfigurer} keeps the default
     * command, which sends {@code builder}'s dump.
     */
    static @NotNull DebugDumpProvider of(
            @NotNull DebugDumpTopic topic,
            boolean includeInBundle,
            boolean groupDefault,
            int bundleOrder,
            @NotNull Supplier<DebugDumpBuilder.RootDump> builder,
            @Nullable Consumer<LiteralArgumentBuilder<FabricClientCommandSource>> commandConfigurer
    ) {
        return new DebugDumpProvider() {
            @Override
            public @NotNull DebugDumpTopic topic() {
                return topic;
            }

            @Override
            public boolean includeInBundle() {
                return includeInBundle;
            }

            @Override
            public boolean isGroupDefault() {
                return groupDefault;
            }

            @Override
            public int bundleOrder() {
                return bundleOrder;
            }

            @Override
            public void configureCommand(@NotNull LiteralArgumentBuilder<FabricClientCommandSource> node) {
                if (commandConfigurer != null) {
                    commandConfigurer.accept(node);
                } else {
                    DebugDumpProvider.super.configureCommand(node);
                }
            }

            @Override
            public @NotNull DebugDumpBuilder.RootDump build() {
                return builder.get().withSourceKey(topic.key());
            }

            @Override
            public String toString() {
                return "DebugDumpProvider[" + topic.key() + "]";
            }
        };
    }
}
