package com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities;

import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import org.jetbrains.annotations.NotNull;

/**
 * Sub-capability of {@link ConfirmableLayout} for order placement confirmation screens.
 */
public interface OrderConfirmLayout extends ConfirmableLayout {
    @NotNull TransactionType.Side getSide();
}
