package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.features.ItemModifiersFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.components.CustomDataComponentsFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.gui.BazaarScreenFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;

/** Shared ordered fixture stack for {@code SingleRestrictionHelperTest} and {@code MultiRestrictionHelperTest}. */
@Tag("integration")
@Tag("headless-runtime")
public abstract class RestrictionHelperContractTest {
    @Order(1)
    @RegisterExtension
    protected final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    protected final BazaarScreenFixture screenFixture = BazaarScreenFixture.extension();

    @Order(3)
    @RegisterExtension
    protected final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @Order(4)
    @RegisterExtension
    protected final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    @Order(5)
    @RegisterExtension
    protected final CustomDataComponentsFixture customDataComponents = CustomDataComponentsFixture.extension();

    @Order(6)
    @RegisterExtension
    protected final ItemModifiersFixture itemModifiers = ItemModifiersFixture.extension();

    @Order(7)
    @RegisterExtension
    protected final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();
}
