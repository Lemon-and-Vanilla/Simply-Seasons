package com.seasons.gametest;

import com.seasons.config.SeasonsConfig;
import com.seasons.world.SnowCatchUp;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Weather replay for chunks that weren't loaded:
 * <ul>
 *   <li>A storm during a warm spell is rain, so it must not give new chunks snow later.</li>
 *   <li>Chunks generated after a winter storm get the same snowpack as the chunks that were
 *       loaded during it.</li>
 *   <li>Flying fast across new land, the chunks around you are caught up straight away and the
 *       rest of the queue drains within seconds.</li>
 *   <li>Snow that melted during a warm spell doesn't come back when it turns cold again, either
 *       in new chunks or in chunks that were unloaded during the warm spell.</li>
 * </ul>
 * Rates are cranked up (and kept constant, since replay uses the current config) so a few
 * minutes of storms and thaws do a season's worth of work.
 */
public class ReplayTest implements FabricClientGameTest {
    private static final int R = 24;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        Fast.enable();
        SeasonsConfig cfg = SeasonsConfig.get();
        float melt = cfg.meltChancePerChunkTick, snowfall = cfg.snowfallChancePerChunkTick, veg = cfg.vegetationChancePerChunkTick;
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            cfg.snowfallChancePerChunkTick = 1f;
            cfg.meltChancePerChunkTick = 1f;
            cfg.vegetationChancePerChunkTick = 0f;
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("time set 1000"); // early morning: cold enough in winter for snow to stack

            // --- A: a storm in mild early autumn is rain, not snow ---
            server.runCommand("season set autumn");
            server.runCommand("weather rain");
            context.waitTicks(600 / Fast.SPEED);
            server.runCommand("weather clear");
            context.waitTicks(200); // rain fades out over ~100 ticks and still counts until it does
            server.runCommand("season set winter");
            server.runCommand("season skip 4");
            context.waitTicks(40);
            Snow afterRain = visit(context, server, 4000, "replay-1-after-autumn-rain");
            check(afterRain.columns == 0, "A warm autumn rainstorm gave new winter chunks snow: " + afterRain);

            // --- B: a real winter storm, then new chunks elsewhere should match ---
            server.runCommand("weather rain");
            context.waitTicks(900 / Fast.SPEED);
            server.runCommand("weather clear");
            context.waitTicks(200);
            Snow live = server.computeOnServer(s -> count(s, 4000));
            log("live storm", live);
            check(live.columns > 0, "No snow fell during the winter storm");
            Snow fresh = visit(context, server, -4000, "replay-2-fresh-after-storm");
            check(fresh.maxLayers == live.maxLayers, "New chunks' depth " + fresh + " doesn't match the storm's " + live);
            check(fresh.columns >= live.columns * 0.9, "New chunks have less snow cover than live ones: " + fresh + " vs " + live);
            check(fresh.layers <= live.layers * 1.3, "New chunks have much deeper snow than live ones: " + fresh + " vs " + live);

            // --- D: flying fast (40 blocks/s) over new land; nearby chunks must keep up ---
            int x = -4000, peak = 0;
            for (int i = 0; i < 150; i++) {
                x -= 4;
                server.runCommand("tp @p " + x + " -59 0 90 8");
                context.waitTicks(2);
                peak = Math.max(peak, server.computeOnServer(SnowCatchUp::pendingOverworld));
            }
            context.waitTicks(10);
            int endX = x;
            Snow flying = server.computeOnServer(s -> count(s, endX));
            int left = server.computeOnServer(SnowCatchUp::pendingReadyOverworld);
            log("after flight", flying);
            context.takeScreenshot("replay-2b-after-flight");
            int drain = 0;
            while (server.computeOnServer(SnowCatchUp::pendingReadyOverworld) > 0 && drain < 600) {
                context.waitTicks(5);
                drain += 5;
            }
            int edge = server.computeOnServer(SnowCatchUp::pendingOverworld);
            System.out.printf("[SeasonsTest] replay flight: peak queue=%d, ready on landing=%d, drained in %d ticks, edge chunks waiting=%d%n", peak, left, drain, edge);
            check(flying.columns >= live.columns * 0.9, "Chunks around a flying player weren't caught up: " + flying + " vs " + live);
            check(drain < 600, "Catch-up queue didn't drain within 30 s of landing");
            // Chunks at the very edge of view wait for their neighbours. A few more may finish
            // loading meanwhile, but a cascade (catch-up loading chunks that queue more) would grow
            // the queue without limit.
            context.waitTicks(200);
            int edgeLater = server.computeOnServer(SnowCatchUp::pendingOverworld);
            int readyLater = server.computeOnServer(SnowCatchUp::pendingReadyOverworld);
            System.out.printf("[SeasonsTest] replay flight: 200 ticks later edge chunks waiting=%d, ready=%d%n", edgeLater, readyLater);
            check(edgeLater <= edge * 3 / 2 + 8, "Catch-up keeps queuing more chunks while standing still: " + edge + " -> " + edgeLater);
            check(readyLater == 0, "Chunks with all neighbours loaded are still waiting: " + readyLater);
            visit(context, server, -4000, "replay-2c-back");

            // --- C: a warm spell melts it all, then it turns cold with no new snow ---
            server.runCommand("season set spring");
            server.runCommand("season skip 6");
            context.waitTicks(2000 / Fast.SPEED);
            server.runCommand("season set winter");
            server.runCommand("season skip 4");
            context.waitTicks(40);
            Snow liveThawed = server.computeOnServer(s -> count(s, -4000));
            log("live thawed", liveThawed);
            // Live melting is random per column, so allow a few stragglers there (replay has none).
            check(liveThawed.columns <= live.columns / 50, "Loaded chunks didn't melt in the warm spell: " + liveThawed);
            Snow freshCold = visit(context, server, 8000, "replay-3-fresh-after-thaw");
            check(freshCold.columns == 0, "Snow that melted came back in new chunks: " + freshCold);
            Snow returned = visit(context, server, 4000, "replay-4-returned-after-thaw");
            check(returned.columns == 0, "Chunks unloaded during the warm spell kept their snow: " + returned);
        } finally {
            cfg.meltChancePerChunkTick = melt;
            cfg.snowfallChancePerChunkTick = snowfall;
            cfg.vegetationChancePerChunkTick = veg;
        }
    }

    private static Snow visit(ClientGameTestContext context, TestServerContext server, int x, String screenshot) {
        server.runCommand("tp @p " + x + " -59 0 0 8");
        context.waitTicks(200);
        Snow snow = server.computeOnServer(s -> count(s, x));
        log("at x=" + x, snow);
        context.takeScreenshot(screenshot);
        return snow;
    }

    private record Snow(int columns, int layers, int maxLayers) {}

    private static Snow count(MinecraftServer server, int cx) {
        var level = server.overworld();
        int columns = 0, layers = 0, max = 0;
        for (BlockPos p : BlockPos.betweenClosed(cx - R, -61, -R, cx + R, -40, R)) {
            BlockState s = level.getBlockState(p);
            if (!s.is(Blocks.SNOW)) continue;
            int l = s.getValue(SnowLayerBlock.LAYERS);
            columns++;
            layers += l;
            max = Math.max(max, l);
        }
        return new Snow(columns, layers, max);
    }

    private static void log(String stage, Snow s) {
        System.out.printf("[SeasonsTest] replay %-14s snow columns=%d layers=%d max=%d%n", stage, s.columns, s.layers, s.maxLayers);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
