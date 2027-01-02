package com.github.mkram17.bazaarutils.commands.registry;

import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.RootCommand;
import com.github.mkram17.bazaarutils.commands.debug.developer.DeveloperCommands;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;

import lombok.Getter;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;

@NullMarked
@RootCommand.Subcommand
public final class RegistryCommands implements RootCommand.Child {
    private final List<Child> subcommands;

    public RegistryCommands(List<Child> subcommands) {
        this.subcommands = List.copyOf(subcommands);
    }

    @Override
    public List<? extends BazaarUtilsCommand> children() {
        return subcommands;
    }


    @Getter
    public final String commandName = "registry";

    @Getter
    public final Component description = Component.literal("Commands to interact with the prices registry.").withStyle(ChatFormatting.GRAY);

    @Override
    public boolean shouldRegister() {
        return DeveloperCommands.isEnabled();
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Subcommand mounted under {@link RegistryCommands}. */
    public interface Child extends BazaarUtilsCommand {}

    /** Registers a {@link Child} subcommand under {@link RegistryCommands}. */
    @BazaarUtilsBinding(contract = Child.class)
    @Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
    @Retention(RetentionPolicy.CLASS)
    public @interface Subcommand {
        int priority() default 0;
    }
}
