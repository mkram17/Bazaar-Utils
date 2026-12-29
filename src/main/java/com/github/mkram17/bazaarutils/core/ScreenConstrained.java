package com.github.mkram17.bazaarutils.core;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;

public interface ScreenConstrained {

    @NotNull ScreenMatcher<BazaarScreenType> screenConstraints();

    default @NotNull BazaarScreenType @NotNull [] getTargetScreens() {
        return new BazaarScreenType[0];
    }

    default boolean appliesToScreen(@Nullable ScreenContext context) {
        if (context == null) return false;

        BazaarScreenType[] userScreens = getTargetScreens();

        if (userScreens.length > 0) {
            for (BazaarScreenType screenType : userScreens) {
                if (context.is(screenType)) return true;
            }

            return false;
        }

        return screenConstraints().matches(context);
    }

    default boolean inCorrectScreen(@NotNull ContainerLoadedEvent event) {
        return appliesToScreen(event.asContext());
    }

    default boolean inCorrectScreen() {
        return appliesToScreen(ScreenManager.getInstance().currentOrNull());
    }
}
