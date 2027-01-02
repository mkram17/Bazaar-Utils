package com.github.mkram17.bazaarutils.events.predicates;

import com.github.mkram17.bazaarutils.core.ScreenConstrained;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Restricts a {@code @Subscription} handler to bazaar screens. Three mutually exclusive modes
 * select which screens match:
 * <ul>
 *   <li>{@link #value()} — an explicit whitelist;</li>
 *   <li>{@link #any()} — any {@link BazaarScreenType};</li>
 *   <li>{@link #useConstraintsInterface()} — delegate to the registering instance's
 *       {@link ScreenConstrained}.</li>
 * </ul>
 * {@link #except()} additionally removes screens from the match in every mode.
 *
 * <p>{@link #previous()} is orthogonal to all three: it swaps WHICH screen gets tested — the
 * screen the player just left, rather than the current one — for handlers of screen-transition
 * events such as {@link ScreenChangeEvent}. It never matches on event types that carry no such
 * transition.</p>
 *
 * <p>Every attribute has a default, so a bare {@code @OnlyBazaarScreen} — or one that supplies
 * only {@link #except()} — names no screens. That form behaves as {@code any = true}, i.e. "any
 * bazaar screen", so {@code @OnlyBazaarScreen(except = MAIN_PAGE)} means "any bazaar screen but
 * the main page".</p>
 *
 * <p><strong>Note:</strong> the modes are meant to be used one at a time, but this is not
 * validated. If more than one is set, {@code BazaarScreenEventPredicateProvider} resolves them in
 * the order {@code useConstraintsInterface} &gt; {@code any} &gt; {@code value}, silently ignoring
 * the others.</p>
 */
@NullMarked
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface OnlyBazaarScreen {

    /**
     * Explicit screen whitelist.
     * Mutually exclusive with {@code any = true} and {@code useConstraintsInterface = true}.
     * Leaving this empty with no other mode set matches any bazaar screen.
     */
    BazaarScreenType[] value() default {};

    /**
     * Screens to exclude from matching.
     * Applies to all three modes (explicit {@code value}, {@code any}, and delegated
     * {@code useConstraintsInterface}).
     */
    BazaarScreenType[] except() default {};

    /** Match any {@link BazaarScreenType}. Mutually exclusive with {@code value()}. */
    boolean any() default false;

    /**
     * Delegate the screen list to the registering instance's
     * {@link ScreenConstrained#appliesToScreen}.
     * Mutually exclusive with {@code value()} and {@code any}.
     */
    boolean useConstraintsInterface() default false;

    /**
     * Matches against the screen the player just left instead of the current one,
     * resolved via {@link com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager#find}
     * from {@link ScreenChangeEvent#getOldScreen()}.
     */
    boolean previous() default false;
}
