package com.github.mkram17.bazaarutils.events.predicates;

import com.github.mkram17.bazaarutils.core.ScreenConstrained;
import com.github.mkram17.bazaarutils.core.module.RegistrationScope;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenScoped;

import kotlin.jvm.functions.Function2;
import net.minecraft.client.gui.screens.Screen;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.EventPredicateProvider;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

import java.lang.reflect.Method;

@NullMarked
public class BazaarScreenEventPredicateProvider implements EventPredicateProvider {
    @Override
    public @Nullable Function2<SkyBlockEvent, Object, Boolean> getPredicate(Method method) {
        if (!method.isAnnotationPresent(OnlyBazaarScreen.class)) return null;

        OnlyBazaarScreen annotation = method.getAnnotation(OnlyBazaarScreen.class);
        boolean previous = annotation.previous();

        if (annotation.useConstraintsInterface()) {
            ScreenConstrained constrained = resolveConstrained(method);

            ScreenMatcher<BazaarScreenType> exclusions = annotation.except().length > 0
                    ? BazaarScreenMatcher.any().except(annotation.except())
                    : null;

            return (event, ctx) -> {
                ScreenContext context = resolveContext(event, previous);
                if (previous && context == null) return false;
                if (exclusions != null && !exclusions.matches(context)) return false;

                return constrained.appliesToScreen(context);
            };
        }

        // Every attribute has a default, so a bare @OnlyBazaarScreen — or one that supplies only
        // except() — names no screens at all. That reads as "any bazaar screen", which is a mode
        // that already exists, so fall back to it rather than building an empty whitelist that
        // would silently match nothing.
        ScreenMatcher<BazaarScreenType> matcher = annotation.any() || annotation.value().length == 0
                ? BazaarScreenMatcher.any()
                : BazaarScreenMatcher.of(annotation.value());

        if (annotation.except().length > 0) {
            matcher = matcher.except(annotation.except());
        }

        ScreenMatcher<BazaarScreenType> finalMatcher = matcher;

        return (event, ctx) -> finalMatcher.matches(resolveContext(event, previous));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * Resolves the {@link ScreenContext} a predicate should test against.
     *
     * <p>{@code previous=true} resolves the screen the player just left rather than the current
     * one. Only {@link ScreenChangeEvent} carries that, and its {@code oldScreen} {@link Screen}
     * is resolved to the entry {@link ScreenManager} recorded for that instance.
     */
    private static @Nullable ScreenContext resolveContext(SkyBlockEvent event, boolean previous) {
        if (previous) {
            if (!(event instanceof ScreenChangeEvent sce)) return null;

            return ScreenManager.getInstance().find(sce.getOldScreen()).orElse(null);
        }

        if (event instanceof ScreenScoped scoped && scoped.getScreenContext() != null) {
            return scoped.getScreenContext();
        }

        return ScreenManager.getInstance().currentOrNull();
    }

    private static ScreenConstrained resolveConstrained(Method method) {
        Object instance = RegistrationScope.current()
                .map(RegistrationScope::getInstance)
                .orElseThrow(() -> new IllegalStateException(
                        "@OnlyBazaarScreen(useConstraintsInterface) built outside registration context on "
                                + qualifiedName(method)));

        if (!(instance instanceof ScreenConstrained sc)) {
            throw new IllegalStateException(
                    "@OnlyBazaarScreen on " + qualifiedName(method)
                            + ": useConstraintsInterface=true but instance does not implement ScreenConstrained.");
        }

        return sc;
    }

    private static String qualifiedName(Method method) {
        return method.getDeclaringClass().getName() + "#" + method.getName();
    }
}
