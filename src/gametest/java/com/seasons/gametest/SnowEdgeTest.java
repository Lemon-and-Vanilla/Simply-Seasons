package com.seasons.gametest;

import com.mojang.datafixers.util.Pair;
import com.seasons.world.SeasonalWorldTicker;
import com.seasons.world.SnowCatchUp;
import com.seasons.world.Temperature;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * The edge of a snowy biome in a freshly generated normal world. With the temperature blend, the
 * outer part of a snowy biome next to a warmer one is above freezing, so it has no snow in
 * autumn. Where the snow stops shouldn't be a smooth, perfectly clean line, but a patchy band.
 * Measures snow cover in 16-block bins from deep in the snowy biome out across its border.
 */
public class SnowEdgeTest implements FabricClientGameTest {
    private static final int INSIDE = 320, MIN_INSIDE = 200, OUTSIDE = 48, HALF_WIDTH = 24;

    record Edge(int x, int z, int dx, int dz, String inside, String outside) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        // New chunks replay the world's weather log at the test speed, so it must be normal here.
        Fast.disable();
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(s -> s.setSeed("seasons-snow-edge")).create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(100);
            server.runCommand("gamemode spectator @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("weather clear");
            server.runCommand("time set 6000");
            server.runCommand("season set autumn");
            server.runCommand("season skip 4");

            Edge edge = server.computeOnServer(s -> findEdge(s.overworld()));
            check(edge != null, "No snowy plains bordering a warm biome found");
            System.out.println("[SeasonsTest] snowedge: " + edge);
            int mx = edge.x - edge.dx * (INSIDE - OUTSIDE) / 2, mz = edge.z - edge.dz * (INSIDE - OUTSIDE) / 2;
            context.runOnClient(c -> c.options.renderDistance().set(16));
            server.runCommand("tp @p " + mx + " 260 " + mz + " 0 90");
            context.waitTicks(100);
            for (int i = 0; i < 120 && server.computeOnServer(SnowCatchUp::pendingOverworld) > 0; i++) context.waitTicks(20);
            context.waitTicks(60);
            System.out.println("[SeasonsTest] snowedge: profile from inside the snowy biome out (t = blocks past the border):"
                    + server.computeOnServer(s -> profile(s.overworld(), edge)));
            context.takeScreenshot("snow-edge-new-chunks");
            int nearBorder = server.computeOnServer(s -> snowShare(s.overworld(), edge, -128, -16));
            System.out.printf("[SeasonsTest] snowedge: snow in the snowy biome's outer 128 blocks: %d%%%n", nearBorder);
            check(nearBorder > 20, "The warm outer part of the snowy biome has no snow in new chunks: " + nearBorder + "%");

            // Two autumn days and nights (sped up): the warm outer part thaws gradually.
            Fast.enable();
            for (int d = 0; d < 2; d++) {
                for (int t = 0; t < 24000; t += 3000) {
                    server.runCommand("time set " + t);
                    context.waitTicks(60);
                }
            }
            server.runCommand("time set 6000");
            context.waitTicks(40);
            System.out.println("[SeasonsTest] snowedge: after two days:" + server.computeOnServer(s -> profile(s.overworld(), edge)));
            context.takeScreenshot("snow-edge-two-days-later");
        }
    }

    private static boolean snowy(Holder<Biome> biome) {
        return biome.is(Biomes.SNOWY_PLAINS) || biome.is(Biomes.SNOWY_TAIGA) || biome.is(Biomes.ICE_SPIKES);
    }

    /** Land that isn't snowy: not ocean, river, beach, frozen or mountain peaks. */
    private static boolean temperate(Holder<Biome> biome) {
        String n = name(biome);
        return !snowy(biome) && biome.value().getBaseTemperature() >= 0.6f && !n.contains("ocean") && !n.contains("river") && !n.contains("beach")
                && !n.contains("frozen") && !n.contains("peaks") && !n.contains("slopes") && !n.contains("grove");
    }

    /** A border where a snowy biome (snowy for MIN_INSIDE blocks) meets temperate land, near the nearest snowy biome. */
    private static Edge findEdge(ServerLevel level) {
        Pair<BlockPos, Holder<Biome>> found = level.findClosestBiome3d(SnowEdgeTest::snowy, new BlockPos(0, 70, 0), 6400, 32, 64);
        System.out.println("[SeasonsTest] snowedge: nearest snowy biome " + (found == null ? "none" : found.getFirst() + " " + name(found.getSecond())));
        if (found == null) return null;
        BlockPos start = found.getFirst();
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int ox = -1024; ox <= 1024; ox += 128) {
            for (int oz = -1024; oz <= 1024; oz += 128) {
                int sx = start.getX() + ox, sz = start.getZ() + oz;
                if (!snowy(level.getBiome(new BlockPos(sx, 70, sz)))) continue;
                for (int[] d : dirs) {
                    // Snowy for at least MIN_INSIDE blocks back, then temperate for OUTSIDE ahead.
                    boolean deep = true;
                    for (int k = 8; k <= MIN_INSIDE && deep; k += 8) deep = level.getBiome(new BlockPos(sx - d[0] * k, 70, sz - d[1] * k)).is(Biomes.SNOWY_PLAINS);
                    if (!deep) continue;
                    for (int t = 0; t < 1000; t += 4) {
                        Holder<Biome> b = level.getBiome(new BlockPos(sx + d[0] * t, 70, sz + d[1] * t));
                        if (snowy(b)) continue;
                        if (!temperate(b)) break;
                        int ex = sx + d[0] * t, ez = sz + d[1] * t;
                        boolean clean = true;
                        for (int k = 4; k <= OUTSIDE && clean; k += 8) clean = temperate(level.getBiome(new BlockPos(ex + d[0] * k, 70, ez + d[1] * k)));
                        if (clean) return new Edge(ex, ez, d[0], d[1], name(level.getBiome(new BlockPos(ex - d[0] * 8, 70, ez - d[1] * 8))), name(b));
                        break;
                    }
                }
            }
        }
        return null;
    }

    private static String name(Holder<Biome> b) {
        return b.unwrapKey().map(k -> k.identifier().getPath()).orElse("?");
    }

    /** Per 16-block bin across the border: share of snowy-biome columns, share with snow, and the year-round temperature. */
    private static String profile(ServerLevel level, Edge e) {
        StringBuilder out = new StringBuilder();
        int lx = -e.dz, lz = e.dx; // across the transect
        for (int t0 = -INSIDE; t0 < OUTSIDE; t0 += 16) {
            int cols = 0, snowyBiome = 0, snow = 0;
            float still = 0f;
            for (int t = t0; t < t0 + 16; t++) {
                for (int w = -HALF_WIDTH; w <= HALF_WIDTH; w += 2) {
                    int x = e.x + e.dx * t + lx * w, z = e.z + e.dz * t + lz * w;
                    BlockPos column = new BlockPos(x, 0, z);
                    if (!level.hasChunkAt(column)) continue;
                    BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
                    cols++;
                    if (snowy(level.getBiome(top))) snowyBiome++;
                    if (SeasonalWorldTicker.findSnow(level, top) != null || SeasonalWorldTicker.isDusted(level, top)) snow++;
                    still += Temperature.climate(level, top).still();
                }
            }
            if (cols == 0) {
                out.append(String.format("%n   t=%4d: not loaded", t0));
                continue;
            }
            float c = (still / cols - Temperature.FREEZING) * 25f;
            out.append(String.format("%n   t=%4d: snowy biome %3d%%  snow %3d%%  year-round %5.1f°C  %s",
                    t0, 100 * snowyBiome / cols, 100 * snow / cols, c, "#".repeat(20 * snow / cols)));
        }
        return out.toString();
    }

    /** Percent of snowy-biome columns with snow, from t0 to t1 blocks past the border. */
    private static int snowShare(ServerLevel level, Edge e, int t0, int t1) {
        int lx = -e.dz, lz = e.dx, cols = 0, snow = 0;
        for (int t = t0; t < t1; t++) {
            for (int w = -HALF_WIDTH; w <= HALF_WIDTH; w += 2) {
                BlockPos column = new BlockPos(e.x + e.dx * t + lx * w, 0, e.z + e.dz * t + lz * w);
                if (!level.hasChunkAt(column)) continue;
                BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
                if (!snowy(level.getBiome(top))) continue;
                cols++;
                if (SeasonalWorldTicker.findSnow(level, top) != null || SeasonalWorldTicker.isDusted(level, top)) snow++;
            }
        }
        return cols == 0 ? 0 : 100 * snow / cols;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
