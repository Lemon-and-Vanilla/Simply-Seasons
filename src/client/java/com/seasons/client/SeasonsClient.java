package com.seasons.client;

import com.seasons.SeasonsMod;
import com.seasons.client.compat.FarTerrain;
import com.seasons.config.SeasonsConfig;
import com.seasons.network.ClimateCellsPayload;
import com.seasons.network.SeasonSyncPayload;
import com.seasons.season.SeasonCalendar;
import com.seasons.world.TemperatureBlend;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;

public class SeasonsClient implements ClientModInitializer {
    /** Only run seasons client-side when the server has the mod and told us its calendar. */
    private static boolean synced = false;
    private static final int UNSET = Integer.MIN_VALUE;
    private static final int DISABLED = Integer.MIN_VALUE + 1;
    private static int lastColorStep = UNSET;
    private static KeyMapping monitorKey;
    private static KeyMapping mapKey;

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(SeasonSyncPayload.TYPE, (payload, context) -> {
            payload.apply();
            synced = true;
            lastColorStep = UNSET; // force a color refresh with the new calendar
        });

        ClientPlayNetworking.registerGlobalReceiver(ClimateCellsPayload.TYPE, (payload, context) -> {
            if (context.client().level != null) {
                TemperatureBlend.acceptCells(context.client().level, payload.spacing(), payload.reset(), payload.keys(), payload.blends());
            }
        });

        FarTerrain.init();

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            TemperatureBlend.clearClient();
            FarTerrain.clear();
            SeasonAmbience.clear();
            synced = false;
            lastColorStep = UNSET;
            SeasonColors.set(0, false);
            TemperatureBlend.setContext(null);
            // In single-player the integrated server shuts down too and deactivates on its own;
            // on a remote server nothing else will.
            if (!client.hasSingleplayerServer()) SeasonCalendar.deactivate();
        });

        monitorKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.seasons.temperature_monitor", InputConstants.KEY_J, KeyMapping.Category.MISC));
        mapKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.seasons.temperature_map", InputConstants.KEY_K, KeyMapping.Category.MISC));

        SnowyLeavesModel.register();

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudElementRegistry.attachElementAfter(VanillaHudElements.MISC_OVERLAYS,
                Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "season_hud"), SeasonHud::render);
        HudElementRegistry.attachElementAfter(VanillaHudElements.MISC_OVERLAYS,
                Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "temperature_monitor"), TemperatureMonitor::render);
        HudElementRegistry.attachElementAfter(VanillaHudElements.MISC_OVERLAYS,
                Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "temperature_map"), TemperatureMap::render);
    }

    /** Puts changed color settings on screen: redraws the chunks in view on the next tick. */
    public static void refreshColors() {
        lastColorStep = UNSET;
    }

    private void tick(Minecraft client) {
        while (monitorKey.consumeClick()) TemperatureMonitor.toggle();
        while (mapKey.consumeClick()) TemperatureMap.toggle();
        // Temperature lookups on the client thread (rain vs snow, HUD) sample the client's world.
        TemperatureBlend.setContext(client.level);
        TemperatureMonitor.tick(client);
        TemperatureMap.tick(client);
        if (!synced || client.level == null) return;
        SeasonCalendar.update(client.level.getOverworldClockTime());
        SeasonHud.tick(client);
        SeasonAmbience.tick(client);
        SeasonParticles.tick(client);
        refreshColorsIfNeeded(client);
        FarTerrain.tick(client);
    }

    /**
     * Grass and leaf colors are baked into chunk meshes, so they only change when chunks are
     * rebuilt. Rebuild a limited number of times per year, each time nudging the colors along.
     */
    private void refreshColorsIfNeeded(Minecraft client) {
        SeasonsConfig cfg = SeasonsConfig.get();
        if (!cfg.enableSeasonalColors) {
            if (lastColorStep != DISABLED) {
                SeasonColors.set(0, false);
                lastColorStep = DISABLED;
                reloadChunks(client);
            }
            return;
        }
        SeasonColors.setGrassPatches(cfg.patchyWinterGrass, client.options.biomeBlendRadius().get());
        int steps = cfg.colorRefreshesPerYear;
        int step = (int) Math.floor(SeasonCalendar.yearProgress() * steps) % steps;
        if (step == lastColorStep) return;
        lastColorStep = step;
        SeasonColors.set((step + 0.5) / steps, true);
        reloadChunks(client);
    }

    /**
     * Re-meshes the chunks in view so new tints show up. This marks sections dirty, the same as
     * a block change would (old meshes stay visible until the new ones are ready, and Sodium
     * picks it up too). A full renderer reset (invalidateCompiledGeometry) left the world blank.
     */
    private static void reloadChunks(Minecraft client) {
        FarTerrain.colorsChanged();
        if (client.level == null || client.player == null) return;
        client.level.clearTintCaches();
        int r = client.options.getEffectiveRenderDistance() + 1;
        SectionPos center = SectionPos.of(client.player.blockPosition());
        client.level.setSectionRangeDirty(center.x() - r, client.level.getMinSectionY(), center.z() - r,
                center.x() + r, client.level.getMaxSectionY(), center.z() + r);
    }
}
