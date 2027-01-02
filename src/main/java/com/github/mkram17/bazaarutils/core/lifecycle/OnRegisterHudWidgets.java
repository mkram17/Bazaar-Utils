package com.github.mkram17.bazaarutils.core.lifecycle;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import net.minecraft.client.gui.components.AbstractWidget;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;

/**
 * Supplies fresh {@link AbstractWidget} instances each time a screen initializes or refreshes
 * its widgets via {@code WidgetManager.refresh()}.
 */
@NullMarked
@FunctionalInterface
public interface OnRegisterHudWidgets {
    List<? extends AbstractWidget> createWidgets();

    /** Materializes fresh {@link AbstractWidget} instances from every registered provider with per-provider error isolation. */
    static List<AbstractWidget> materializeWidgets() {
        List<AbstractWidget> widgets = new ArrayList<>();
        for (OnRegisterHudWidgets provider : Dispatcher.activeProviders) {
            try {
                widgets.addAll(provider.createWidgets());
            } catch (Exception exception) {
                Dispatcher.LOG.error("OnRegisterHudWidgets provider failed: {}", provider.getClass().getName(), exception);
            }
        }

        return widgets;
    }

    /** Collects every {@link OnRegisterHudWidgets} binding through constructor DI. */
    @BazaarUtilsModule(phase = InitPhase.LATE_INIT)
    final class Dispatcher implements OnModuleInit {
        private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OnRegisterHudWidgets.class);
        private static volatile List<OnRegisterHudWidgets> activeProviders = List.of();

        private final List<OnRegisterHudWidgets> providers;

        public Dispatcher(List<OnRegisterHudWidgets> providers) {
            this.providers = List.copyOf(providers);
        }

        @Override
        public void onModuleInit() {
            activeProviders = this.providers;
        }
    }
}
