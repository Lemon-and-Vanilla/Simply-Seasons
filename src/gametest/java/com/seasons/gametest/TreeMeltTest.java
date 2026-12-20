package com.seasons.gametest;

import com.seasons.config.SeasonsConfig;
import com.seasons.world.Temperature;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Snow under trees melts slower than snow in the open: it's in the shade. Covers a field with
 * oak and birch trees in snow, then measures how much melts in the open and under the trees,
 * at noon and at night, with the trees bare (early spring) and in leaf (later spring).
 */
public class TreeMeltTest implements FabricClientGameTest {
    private static final int R = 28, SNOW_Y = -60, LAYERS = 6, MELT_TICKS = 300;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        Fast.enable();
        SeasonsConfig cfg = SeasonsConfig.get();
        float snowfall = cfg.snowfallChancePerChunkTick, melt = cfg.meltChancePerChunkTick, veg = cfg.vegetationChancePerChunkTick;
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            cfg.snowfallChancePerChunkTick = 0f;
            cfg.vegetationChancePerChunkTick = 0f;
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamerule max_block_modifications 10000000");
            server.runCommand("weather clear");
            server.runCommand("tp @p 0 -40 -" + (R + 8) + " 0 35");
            context.waitTicks(100);
            int i = 0;
            for (int x = -R + 4; x <= R - 4; x += 9) {
                for (int z = -R + 4; z <= R - 4; z += 9) {
                    String feature = (i++ % 3 == 2) ? "birch" : "oak";
                    server.runCommand("place feature minecraft:" + feature + " " + x + " " + SNOW_Y + " " + z);
                }
            }
            context.waitTicks(20);
            int[] cols = server.computeOnServer(s -> columns(s.overworld()));
            System.out.printf("[SeasonsTest] treemelt: %d open columns, %d under leaves%n", cols[0], cols[1]);

            phase(context, server, "spring", 1, 6000, "bare trees, noon");
            phase(context, server, "spring", 1, 18000, "bare trees, night");
            phase(context, server, "spring", 6, 6000, "leafy trees, noon");
            phase(context, server, "spring", 6, 18000, "leafy trees, night");
            int[] bare = days(context, server, 1, "bare trees");
            int[] leafy = days(context, server, 6, "leafy trees");
            check(bare[1] > bare[0], "Snow under bare trees didn't outlast the open snow: " + bare[1] + " vs " + bare[0] + " days");
            check(leafy[1] > leafy[0], "Snow under leafy trees didn't outlast the open snow: " + leafy[1] + " vs " + leafy[0] + " days");
        } finally {
            cfg.snowfallChancePerChunkTick = snowfall;
            cfg.meltChancePerChunkTick = melt;
            cfg.vegetationChancePerChunkTick = veg;
        }
    }

    private static void phase(ClientGameTestContext context, TestServerContext server, String season, int day, int time, String name) {
        server.runCommand("season set " + season);
        if (day > 1) server.runCommand("season skip " + (day - 1));
        server.runCommand("time set " + time);
        server.runCommand("fill -" + R + " " + SNOW_Y + " -" + R + " " + R + " " + SNOW_Y + " " + R
                + " minecraft:snow[layers=" + LAYERS + "] replace air");
        server.runCommand("fill -" + R + " " + SNOW_Y + " -" + R + " " + R + " " + SNOW_Y + " " + R
                + " minecraft:snow[layers=" + LAYERS + "] replace snow");
        context.waitTicks(20);
        double[] start = server.computeOnServer(s -> depths(s.overworld()));
        context.waitTicks(MELT_TICKS);
        double[] end = server.computeOnServer(s -> depths(s.overworld()));
        float celsius = server.computeOnServer(s -> Temperature.celsiusAt(s.overworld(), new BlockPos(0, SNOW_Y, 0)));
        double open = start[0] - end[0], shade = start[1] - end[1];
        System.out.printf("[SeasonsTest] treemelt: %-18s air %5.1f°C  melted open %.2f layers, under trees %.2f (%.0f%% of open); left open %.2f, trees %.2f%n",
                name, celsius, open, shade, open > 0 ? 100 * shade / open : 0, end[0], end[1]);
        context.takeScreenshot("treemelt-" + name.replace(", ", "-").replace(' ', '-'));
    }

    /**
     * Fresh snow, then whole days and nights (8 time points each) until it's all gone: the
     * day the open snow was (nearly) gone and the day the snow under the trees was.
     */
    private static int[] days(ClientGameTestContext context, TestServerContext server, int day, String name) {
        server.runCommand("season set spring");
        if (day > 1) server.runCommand("season skip " + (day - 1));
        server.runCommand("fill -" + R + " " + SNOW_Y + " -" + R + " " + R + " " + SNOW_Y + " " + R
                + " minecraft:snow[layers=" + LAYERS + "] replace air");
        server.runCommand("fill -" + R + " " + SNOW_Y + " -" + R + " " + R + " " + SNOW_Y + " " + R
                + " minecraft:snow[layers=" + LAYERS + "] replace snow");
        int openGone = -1, treesGone = -1;
        StringBuilder log = new StringBuilder();
        for (int d = 1; d <= 16 && treesGone < 0; d++) {
            for (int t = 0; t < 24000; t += 3000) {
                server.runCommand("time set " + t);
                context.waitTicks(50);
            }
            double[] left = server.computeOnServer(s -> depths(s.overworld()));
            log.append(String.format(" %d:%.1f/%.1f", d, left[0], left[1]));
            if (openGone < 0 && left[0] < 0.5) openGone = d;
            if (treesGone < 0 && left[1] < 0.5) treesGone = d;
        }
        System.out.printf("[SeasonsTest] treemelt: %s, layers left open/trees by day:%s -> open gone day %d, trees gone day %d%n",
                name, log, openGone, treesGone);
        return new int[]{openGone, treesGone < 0 ? 99 : treesGone};
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    /** {open columns, columns under leaves}. */
    private static int[] columns(ServerLevel level) {
        int[] n = new int[2];
        for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) {
            Integer kind = kind(level, x, z);
            if (kind != null) n[kind]++;
        }
        return n;
    }

    /** Average snow layers {in the open, under leaves}. */
    private static double[] depths(ServerLevel level) {
        double[] sum = new double[2];
        int[] n = new int[2];
        for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) {
            Integer kind = kind(level, x, z);
            if (kind == null) continue;
            BlockState s = level.getBlockState(new BlockPos(x, SNOW_Y, z));
            sum[kind] += s.is(Blocks.SNOW) ? s.getValue(SnowLayerBlock.LAYERS) : 0;
            n[kind]++;
        }
        return new double[]{sum[0] / Math.max(1, n[0]), sum[1] / Math.max(1, n[1])};
    }

    /** 0 open, 1 under leaves, null for trunks. */
    private static Integer kind(ServerLevel level, int x, int z) {
        BlockState at = level.getBlockState(new BlockPos(x, SNOW_Y, z));
        if (!at.isAir() && !at.is(Blocks.SNOW)) return null;
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        return top > ground + 1 ? 1 : 0;
    }
}
