package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities;

import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;

import org.jspecify.annotations.NullMarked;

/**
 * Sub-capability of {@link ConfirmableLayout} for order placement confirmation screens.
 */
@NullMarked
public interface OrderConfirmLayout extends ConfirmableLayout {
    TransactionType.Side getSide();
}
