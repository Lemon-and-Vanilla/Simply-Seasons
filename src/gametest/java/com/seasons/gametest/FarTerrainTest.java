package com.seasons.gametest;

import com.seasons.client.compat.DhColumns;
import com.seasons.client.compat.DhGrass;
import com.seasons.client.compat.FarTerrain;
import com.seasons.config.SeasonsConfig;
import com.seasons.far.SnowForecast;
import com.seasons.mixin.BiomeAccessor;
import com.seasons.season.SeasonCalendar;
import com.seasons.season.WeatherHistory;
import com.seasons.world.LakeThaw;
import com.seasons.world.SeasonalWorldTicker;
import com.seasons.world.SnowCatchUp;
import com.seasons.world.TemperatureBlend;
import com.seibel.distanthorizons.core.config.Config;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Properties;

/**
 * Distant Horizons' far terrain follows the seasons, and agrees with what chunks really look like
 * once they load. Needs -PwithDh.
 */
public class FarTerrainTest implements FabricClientGameTest {
    private static final int FAR = Integer.getInteger("seasons.farDistance", 64);

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        if (!FabricLoader.getInstance().isModLoaded("distanthorizons")) {
            System.out.println("[SeasonsTest] far: skipped, Distant Horizons isn't installed");
            return;
        }
        SeasonsConfig cfg = SeasonsConfig.get();
        int redrawSeconds = cfg.farTerrainRedrawSeconds;
        cfg.farTerrainRedrawSeconds = 5;
        // Storms and thaws at 16x, the whole way through: a replay uses one speed for all of it.
        SeasonalWorldTicker.speedForTests = 16;
        try {
            if (!Boolean.getBoolean("seasons.farServerOnly")) singleplayer(context, cfg);
            dedicatedServer(context);
        } finally {
            cfg.farTerrainSeasons = true;
            cfg.farTerrainRedrawSeconds = redrawSeconds;
            SeasonalWorldTicker.speedForTests = 1;
        }
    }

    /** The same over a real connection, where everything the server sends is packed and unpacked. */
    private static void dedicatedServer(ClientGameTestContext context) {
        Properties settings = new Properties();
        settings.setProperty("level-seed", "3");
        settings.setProperty("view-distance", "6");
        settings.setProperty("simulation-distance", "6");
        try (TestDedicatedServerContext server = context.worldBuilder().createServer(settings);
             TestDedicatedServerConnection connection = server.connect()) {
            zero();
            for (String s : new String[]{"gamemode spectator @a", "gamerule advance_weather false", "time set 6000",
                    "weather clear", "season set winter", "season skip 3"}) server.runCommand(s);
            look(context, server, 0, 0);
            context.waitTicks(400);
            // Far from here by now: what's drawn behind us was saved without snow.
            server.runCommand("weather rain");
            for (int x = 100; x <= 400; x += 100) {
                look(context, server, x, 0);
                context.waitTicks(200);
                System.out.println("[SeasonsTest] far: at " + x + ": " + FarTerrain.state() + ", drawn " + DhColumns.DRAWN.get());
            }
            server.runCommand("weather clear");
            server.runCommand("tp @p 400 190 0 90 25");
            noon(context, server);
            settle(context, "dedicated server", 15, 180);
            context.takeScreenshot("far-6-dedicated-server");
            check(FarTerrain.active(), "far terrain support switched itself off on a server");
            check(DhColumns.SNOWED.get() > 1000, "no far snow on a dedicated server");
        }
    }

    private static void singleplayer(ClientGameTestContext context, SeasonsConfig cfg) {
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(s -> s.setSeed("3")).create()) {
            TestServerContext server = world.getServer();
            Dh.prepare(context);
            for (String s : new String[]{"gamemode spectator @a", "gamerule advance_weather false", "time set 6000",
                    "weather clear", "season set summer", "season skip 3"}) server.runCommand(s);
            look(context, server, 0, 0);
            settle(context, "generating", 20, 900 * Math.max(1, FAR * FAR / (64 * 64)));
            context.takeScreenshot("far-1-summer");

            // A storm in winter: the far land goes white on its own, and lakes freeze.
            zero();
            server.runCommand("season set winter");
            server.runCommand("season skip 3");
            noon(context, server);
            settle(context, "winter grass", 15, 180);
            context.takeScreenshot("far-1b-winter-grass");
            check(DhGrass.PATCHED.get() > 1000, "no winter grass patches on far terrain");
            server.runCommand("weather rain");
            context.waitTicks(1200);
            server.runCommand("weather clear");
            noon(context, server);
            settle(context, "winter storm", 15, 180);
            context.takeScreenshot("far-2-winter");
            check(DhColumns.SNOWED.get() > 1000, "no far snow after a winter storm");
            check(DhColumns.FROZEN.get() > 1000, "no far ice in winter");
            compare(server, "winter, live", 0.15f);

            // Land nobody has been to: loading it has to give what the far terrain showed.
            look(context, server, 900, 0);
            context.waitTicks(200);
            server.runOnServer(s -> System.out.println("[SeasonsTest] far: " + SnowCatchUp.pendingReadyOverworld(s) + " chunks still to catch up"));
            compare(server, "winter, newly loaded", 0.15f);
            noon(context, server);
            settle(context, "winter, moved", 10, 600);
            context.takeScreenshot("far-3-winter-moved");

            // Days of winter sun melt the warmer, lower land bare: the far view has to draw that line
            // in the same place, all the way across the loaded chunks.
            for (int i = 1; i <= 3; i++) {
                context.waitTicks(2000);
                compare(server, "winter sun " + i, 0.25f);
            }
            noon(context, server);
            settle(context, "winter sun", 10, 180);
            context.takeScreenshot("far-3b-winter-sun");

            // Half thawed: the hardest to get right, since shade and slopes slow real melting.
            server.runCommand("season set spring");
            for (int i = 1; i <= 4; i++) {
                context.waitTicks(150);
                compare(server, "thaw " + i + ", live", 1f);
            }
            // Lakes thaw bit by bit out there too.
            zero();
            noon(context, server);
            settle(context, "thawing lakes", 10, 180);
            context.takeScreenshot("far-3c-thawing-lakes");
            check(DhColumns.FROZEN.get() > 1000, "far lakes lost all their ice at once");
            look(context, server, 2500, 0);
            context.waitTicks(200);
            compare(server, "thaw, newly loaded", 0.5f);
            look(context, server, 900, 0);

            // Summer, from where the land that was really snowed on is far away.
            zero();
            server.runCommand("season set summer");
            server.runCommand("season skip 3");
            context.waitTicks(1200);
            server.runCommand("tp @p 350 190 0 90 25");
            noon(context, server);
            settle(context, "summer thaw", 15, 180);
            context.takeScreenshot("far-4-summer-again");
            check(DhColumns.CLEARED.get() > 1000, "real snow stayed on far land in summer");
            check(DhColumns.THAWED.get() > 0, "real ice stayed on far lakes in summer");

            // Nothing changes: no more redraws.
            int before = FarTerrain.redraws;
            settle(context, "quiet", 30, 60);
            System.out.println("[SeasonsTest] far: " + (FarTerrain.redraws - before) + " redraws while nothing changed");
            check(FarTerrain.redraws - before <= 1, "far terrain is redrawn though nothing changed");
            check(FarTerrain.active(), "far terrain support switched itself off");

            // Switched off: back to what Distant Horizons saved.
            cfg.farTerrainSeasons = false;
            before = FarTerrain.redraws;
            zero();
            settle(context, "switched off", 10, 60);
            context.takeScreenshot("far-5-switched-off");
            check(FarTerrain.redraws == before + 1 && DhColumns.CLEARED.get() == 0, "switching it off didn't restore far terrain");
            cfg.farTerrainSeasons = true;
        }
    }

    /** Kept apart, so Distant Horizons' classes are only needed once it's known to be there. */
    private static final class Dh {
        static void prepare(ClientGameTestContext context) {
            context.runOnClient(c -> {
                c.options.renderDistance().set(6);
                c.options.simulationDistance().set(6);
                Config.Client.Advanced.Graphics.Quality.lodChunkRenderDistanceRadius.set(FAR);
            });
        }
    }

    private static void check(boolean ok, String problem) {
        if (!ok) throw new AssertionError(problem);
    }

    private static void zero() {
        DhColumns.SNOWED.set(0);
        DhColumns.CLEARED.set(0);
        DhColumns.FROZEN.set(0);
        DhColumns.THAWED.set(0);
    }

    private static void look(ClientGameTestContext context, TestServerContext server, int x, int z) {
        server.runCommand("tp @p " + x + " 190 " + z + " -90 25");
        context.waitTicks(40);
    }

    /** On to the next noon, for a picture by daylight. */
    private static void noon(ClientGameTestContext context, TestServerContext server) {
        long time = server.computeOnServer(s -> s.overworld().getOverworldClockTime());
        server.runCommand("time add " + Math.floorMod(6000 - time, 24000L));
        context.waitTicks(20);
    }

    /** Snow and ice on open spots in loaded chunks, against what far terrain would show there. */
    private static void compare(TestServerContext server, String name, float allowed) {
        server.runOnServer(s -> {
            ServerLevel level = s.overworld();
            SnowForecast forecast = new SnowForecast(WeatherHistory.get(s).segmentsFrom(0), SnowForecast.Rates.current(), level.getGameTime());
            BlockPos player = s.getPlayerList().getPlayers().getFirst().blockPosition();
            int[] snow = new int[3], ice = new int[3]; // spots, real, forecast
            int agree = 0;
            float worst = 0f;
            for (int x = player.getX() - 96; x < player.getX() + 96; x += 3) {
                for (int z = player.getZ() - 96; z < player.getZ() + 96; z += 3) {
                    LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                    if (chunk == null) continue;
                    BlockPos top = new BlockPos(x, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1, z);
                    BlockState at = level.getBlockState(top), below = level.getBlockState(top.below());
                    Biome biome = level.getBiome(top).value();
                    float adjust = ((BiomeAccessor) (Object) biome).seasons$getVanillaTemperature(top, level.getSeaLevel()) - biome.getBaseTemperature();
                    // The far map's climate, which is coarser than the one chunks go by.
                    TemperatureBlend.Sample near = TemperatureBlend.sampleAt(level, top), around = FarTerrain.climateAt(x, z);
                    check(around != null, name + ": the far climate here hasn't arrived");
                    worst = Math.max(worst, Math.abs(near.seasonal() - around.seasonal()));
                    if (below.is(Blocks.ICE) || below.is(Blocks.WATER)) {
                        ice[0]++;
                        if (below.is(Blocks.ICE)) ice[1]++;
                        int depth = 1;
                        while (depth < LakeThaw.MAX_DEPTH && !level.getFluidState(top.below(depth + 1)).isEmpty()) depth++;
                        if (forecast.ice(around, adjust, depth, x, z) > 0) ice[2]++;
                        continue;
                    }
                    boolean real = at.is(Blocks.SNOW) || below.is(Blocks.SNOW);
                    if (!real && !below.is(BlockTags.LEAVES) && !below.isSolidRender()) continue;
                    boolean expected = forecast.snow(around, adjust, x, z) > 0;
                    snow[0]++;
                    if (real) snow[1]++;
                    if (expected) snow[2]++;
                    if (real == expected) agree++;
                }
            }
            System.out.printf("[SeasonsTest] far: %s: snow on %.1f%% of %d open spots, far terrain says %.1f%% (same on %.1f%%); ice on %.1f%% of %d, far %.1f%%; offset %.2f, climate at most %.1f°F off%n",
                    name, 100f * snow[1] / Math.max(1, snow[0]), snow[0], 100f * snow[2] / Math.max(1, snow[0]), 100f * agree / Math.max(1, snow[0]),
                    100f * ice[1] / Math.max(1, ice[0]), ice[0], 100f * ice[2] / Math.max(1, ice[0]), SeasonCalendar.seasonalOffset(), worst * 45f);
            check(ice[0] < 100 || Math.abs(ice[1] - ice[2]) <= 0.25f * ice[0], name + ": far ice doesn't match loaded lakes");
            check(snow[0] == 0 || Math.abs(snow[1] - snow[2]) <= allowed * snow[0], name + ": far snow doesn't match loaded land");
        });
    }

    /** Waits, in real time, until no far column has been drawn for {@code quiet} seconds. */
    private static void settle(ClientGameTestContext context, String name, int quiet, int limit) {
        long start = System.nanoTime(), first = DhColumns.DRAWN.get(), last = first, changed = start, slowest = 0;
        int redraws = FarTerrain.redraws;
        while (System.nanoTime() - changed < quiet * 1_000_000_000L && System.nanoTime() - start < limit * 1_000_000_000L) {
            long t = System.nanoTime();
            context.waitTicks(1);
            slowest = Math.max(slowest, System.nanoTime() - t);
            long now = DhColumns.DRAWN.get();
            if (now != last || FarTerrain.waiting()) {
                last = now;
                changed = System.nanoTime();
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        System.out.println("[SeasonsTest] far: " + name + ": " + FarTerrain.state());
        System.out.printf("[SeasonsTest] far: %s: %d columns over %.1f s, %d redraws, slowest tick %.0f ms; snowed %d, cleared %d, frozen %d, thawed %d%n",
                name, last - first, (changed - start) / 1e9, FarTerrain.redraws - redraws, slowest / 1e6,
                DhColumns.SNOWED.get(), DhColumns.CLEARED.get(), DhColumns.FROZEN.get(), DhColumns.THAWED.get());
    }
}
