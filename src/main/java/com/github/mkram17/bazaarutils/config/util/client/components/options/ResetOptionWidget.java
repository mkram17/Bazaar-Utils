package com.github.mkram17.bazaarutils.config.util.client.components.options;

import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigEntry;
import com.teamresourceful.resourcefulconfig.client.UIConstants;
import com.teamresourceful.resourcefulconfig.client.components.ModSprites;
import com.teamresourceful.resourcefulconfig.client.components.base.SpriteButton;
import com.teamresourceful.resourcefulconfig.client.components.options.types.ResetableWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import org.jspecify.annotations.NullMarked;

import java.util.List;

@NullMarked
public final class ResetOptionWidget {
    private ResetOptionWidget() {}

    public static AbstractWidget of(Runnable onPress) {
        return SpriteButton.builder(12, 12)
                .padding(2)
                .sprite(ModSprites.RESET)
                .tooltip(UIConstants.RESET)
                .onPress(onPress)
                .build();
    }

    /**
     * Mirrors ResourcefulConfig's {@code Options#resetValue} by resetting the backing entry
     * and notifying every {@link ResetableWidget} in the option row.
     */
    public static AbstractWidget forEntry(ResourcefulConfigEntry entry, List<? extends AbstractWidget> widgets) {
        return of(() -> {
            entry.reset();
            for (AbstractWidget widget : widgets) {
                if (widget instanceof ResetableWidget resetable) {
                    resetable.reset();
                }
            }
        });
    }
}
