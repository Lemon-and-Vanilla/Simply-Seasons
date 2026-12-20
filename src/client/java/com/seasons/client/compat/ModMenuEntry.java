package com.seasons.client.compat;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.fabricmc.loader.api.FabricLoader;

/** Mod Menu's settings button, which needs Cloth Config. Only loaded when Mod Menu is installed. */
public class ModMenuEntry implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        if (!FabricLoader.getInstance().isModLoaded("cloth-config")) return ModMenuApi.super.getModConfigScreenFactory();
        return SettingsScreen::create;
    }
}
