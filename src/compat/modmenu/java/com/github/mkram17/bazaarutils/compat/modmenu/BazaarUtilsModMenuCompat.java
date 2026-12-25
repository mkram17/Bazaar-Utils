package com.github.mkram17.bazaarutils.compat.modmenu;

import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

public final class BazaarUtilsModMenuCompat implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return ConfigUtil::createGUI;
    }
}
