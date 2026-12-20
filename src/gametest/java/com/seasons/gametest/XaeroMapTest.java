package com.seasons.gametest;

import com.seasons.client.compat.SeasonFreeMaps;
import com.seasons.config.SeasonsConfig;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import com.mojang.blaze3d.platform.InputConstants;

/**
 * Xaero's World Map with the seasons taken out ({@link SeasonFreeMaps}). Only runs when Xaero's
 * World Map is on the test classpath ({@code ./gradlew runClientGameTest -PwithXaero}).
 *
 * <p>Scene in winter, around the player: plains covered in snow with an iced-over pond (seasonal),
 * next to a snowy-plains strip with snow (natural). With the setting off the map shows all of it
 * white; with it on, only the snowy-plains strip stays white. A last scene melts the
 * snowy-plains strip and thaws a pond in it, as summer would: the map still shows them white.
 */
public class XaeroMapTest implements FabricClientGameTest {
    private static final int GROUND = -61;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        if (!FabricLoader.getInstance().isModLoaded("xaeroworldmap")) {
            System.out.println("[SeasonsTest] xaero: Xaero's World Map not installed, skipping");
            return;
        }
        SeasonsConfig cfg = SeasonsConfig.get();
        boolean original = cfg.seasonFreeWorldMap;
        float snowfall = cfg.snowfallChancePerChunkTick, melt = cfg.meltChancePerChunkTick;
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamerule max_block_modifications 10000000");
            server.runCommand("time set 6000");
            server.runCommand("season set winter");
            server.runCommand("season skip 4");
            cfg.snowfallChancePerChunkTick = 0f; // only the snow placed here
            cfg.meltChancePerChunkTick = 0f;

            checkSavedPixelRules(context);

            cfg.seasonFreeWorldMap = false;
            buildScene(context, server, 0);
            long hiddenBefore = SeasonFreeMaps.HIDDEN_WHILE_MAPPING.get();
            screenshotMap(context, "xaero-seasons-on-map");

            cfg.seasonFreeWorldMap = true;
            context.waitTicks(100);
            // Already-mapped area: Xaero redraws its saved pixels with the seasons taken out.
            screenshotMap(context, "xaero-season-free-saved-map");
            // Fresh area mapped with the setting on: the writer passes over the snow and ice.
            buildScene(context, server, 640);
            long hidden = SeasonFreeMaps.HIDDEN_WHILE_MAPPING.get() - hiddenBefore;
            long neutral = SeasonFreeMaps.NEUTRAL_COLOR_CALLS.get();
            screenshotMap(context, "xaero-season-free-new-map");
            System.out.printf("[SeasonsTest] xaero: hidden while mapping %d (before enabling %d), neutral color lookups %d, saved pixels cleaned %d, snowy ground mapped plain %d%n",
                    hidden, hiddenBefore, neutral, SeasonFreeMaps.CLEANED_SAVED_PIXELS.get(), SeasonFreeMaps.PLAIN_GROUND.get());
            check(hiddenBefore == 0, "Snow was hidden while the setting was off: " + hiddenBefore);
            check(hidden > 1000, "Seasonal snow and ice weren't hidden from the map: " + hidden);
            check(SeasonFreeMaps.PLAIN_GROUND.get() > 1000, "Grass under seasonal snow was mapped as snowy grass");
            check(neutral > 0, "Xaero's color lookups never went through the season-free path");

            // Summer in the snowy plains: no snow on the strip, open water in its pond. The map
            // still draws vanilla's snow and ice there.
            long coverBefore = SeasonFreeMaps.VANILLA_COVER_ADDED.get();
            int x = 1280;
            server.runCommand("tp @p " + x + " 60 0 0 90");
            context.waitTicks(60);
            server.runCommand("fillbiome " + (x - 48) + " -64 20 " + (x + 48) + " 319 40 minecraft:snowy_plains");
            server.runCommand("fill " + (x - 48) + " " + (GROUND + 1) + " -48 " + (x + 48) + " " + (GROUND + 1) + " 48 minecraft:air");
            server.runCommand("fill " + (x - 10) + " " + GROUND + " 24 " + (x + 10) + " " + GROUND + " 36 minecraft:water");
            context.waitTicks(200);
            long cover = SeasonFreeMaps.VANILLA_COVER_ADDED.get() - coverBefore;
            screenshotMap(context, "xaero-snowy-biome-melted");
            System.out.printf("[SeasonsTest] xaero: melted snowy plains mapped with vanilla snow/ice on %d spots%n", cover);
            check(cover > 1500, "The melted snowy plains weren't mapped with vanilla's snow and ice: " + cover);
        } finally {
            cfg.seasonFreeWorldMap = original;
            cfg.snowfallChancePerChunkTick = snowfall;
            cfg.meltChancePerChunkTick = melt;
        }
    }

    /** Plains covered in snow with an iced-over pond, and a snowy-plains strip to the south. */
    private static void buildScene(ClientGameTestContext context, TestServerContext server, int x) {
        server.runCommand("tp @p " + x + " 60 0 0 90");
        context.waitTicks(60);
        server.runCommand("fillbiome " + (x - 48) + " -64 20 " + (x + 48) + " 319 40 minecraft:snowy_plains");
        server.runCommand("fill " + (x - 48) + " " + (GROUND + 1) + " -48 " + (x + 48) + " " + (GROUND + 1) + " 48 minecraft:snow[layers=2]");
        server.runCommand("fill " + (x - 10) + " " + (GROUND - 1) + " -30 " + (x + 10) + " " + (GROUND - 1) + " -14 minecraft:water");
        server.runCommand("fill " + (x - 10) + " " + GROUND + " -30 " + (x + 10) + " " + GROUND + " -14 minecraft:ice");
        server.runCommand("fill " + (x - 10) + " " + (GROUND + 1) + " -30 " + (x + 10) + " " + (GROUND + 1) + " -14 minecraft:air");
        context.waitTicks(200);
    }

    /** Saved snow in the plains becomes grass, ice becomes water; snowy-plains snow stays. */
    private static void checkSavedPixelRules(ClientGameTestContext context) {
        String result = context.computeOnClient(client -> {
            ResourceKey<Biome> plains = ResourceKey.create(Registries.BIOME, Identifier.withDefaultNamespace("plains"));
            ResourceKey<Biome> snowy = ResourceKey.create(Registries.BIOME, Identifier.withDefaultNamespace("snowy_plains"));
            BlockState snow = Blocks.SNOW.defaultBlockState(), ice = Blocks.ICE.defaultBlockState();
            BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState(), water = Blocks.WATER.defaultBlockState();
            return name(SeasonFreeMaps.replacementForSaved(snow, plains, 64)) + " "
                    + name(SeasonFreeMaps.replacementForSaved(ice, plains, 62)) + " "
                    + name(SeasonFreeMaps.replacementForSaved(snow, snowy, 64)) + " "
                    + name(SeasonFreeMaps.replacementForSaved(ice, snowy, 62)) + " "
                    + name(SeasonFreeMaps.replacementForSaved(Blocks.STONE.defaultBlockState(), plains, 64)) + " "
                    + name(SeasonFreeMaps.replacementForSaved(grass, snowy, 63)) + " "
                    + name(SeasonFreeMaps.replacementForSaved(water, snowy, 62)) + " "
                    + name(SeasonFreeMaps.replacementForSaved(grass, plains, 63)) + " "
                    + name(SeasonFreeMaps.replacementForSaved(grass, snowy, 63, false));
        });
        System.out.println("[SeasonsTest] xaero: saved pixels (plains snow, plains ice, snowy snow, snowy ice, stone,"
                + " snowy grass, snowy water, plains grass, snowy grass under water): " + result);
        check(result.equals("grass_block water keep keep keep snow ice keep keep"), "Wrong replacements for saved pixels: " + result);
    }

    private static String name(BlockState state) {
        return state == null ? "keep" : state.getBlock().builtInRegistryHolder().key().identifier().getPath();
    }

    private static void screenshotMap(ClientGameTestContext context, String name) {
        context.getInput().pressKey(InputConstants.KEY_M);
        context.waitTicks(60);
        String screen = context.computeOnClient(c -> String.valueOf(c.gui.screen() == null ? null : c.gui.screen().getClass().getName()));
        System.out.println("[SeasonsTest] xaero: map screen " + screen);
        context.takeScreenshot(name);
        context.runOnClient((Minecraft c) -> c.gui.setScreen(null));
        context.waitTicks(5);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
