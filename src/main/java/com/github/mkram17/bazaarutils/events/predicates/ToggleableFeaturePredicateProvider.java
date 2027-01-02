package com.github.mkram17.bazaarutils.events.predicates;

import com.github.mkram17.bazaarutils.core.ToggleableFeature;
import com.github.mkram17.bazaarutils.core.module.RegistrationScope;

import kotlin.jvm.functions.Function2;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.EventPredicateProvider;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

import java.lang.reflect.Method;

@NullMarked
public class ToggleableFeaturePredicateProvider implements EventPredicateProvider {
    @Override
    public @Nullable Function2<SkyBlockEvent, Object, Boolean> getPredicate(Method method) {
        if (!method.isAnnotationPresent(OnlyWhenEnabled.class)) return null;

        Object instance = RegistrationScope.current()
                .map(RegistrationScope::getInstance)
                .orElseThrow(() -> new IllegalStateException(
                        "@OnlyWhenEnabled predicate built outside of registration context on "
                                + method.getDeclaringClass().getName() + "#" + method.getName()));

        if (!(instance instanceof ToggleableFeature feature)) {
            throw new IllegalStateException("@OnlyWhenEnabled on " + method.getDeclaringClass().getName() + "#" + method.getName() + " but instance does not implement ToggleableFeature");
        }

        return (event, context) -> feature.isEnabled();
    }
}
