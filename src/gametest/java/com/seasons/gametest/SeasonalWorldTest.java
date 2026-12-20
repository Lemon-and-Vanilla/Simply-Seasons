package com.seasons.gametest;

import com.seasons.config.SeasonsConfig;
import com.seasons.season.SeasonCalendar;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SegmentableBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;

/**
 * Builds a small meadow with trees in a flat world, then fast-forwards through the year (by
 * cranking the per-chunk rates) and checks the seasonal world behavior end to end:
 * snow buries plants and stacks; the same plants grow back in the same spots after the thaw;
 * leaf litter falls in autumn; chunks that were unloaded catch up when reloaded; chunks
 * generated in winter match the snowpack around them; snowy biomes stay frozen except summer.
 */
public class SeasonalWorldTest implements FabricClientGameTest {
    private static final int R = 14; // scene radius around 0,0

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        Fast.enable();
        SeasonsConfig cfg = SeasonsConfig.get();
        float snowfall = cfg.snowfallChancePerChunkTick, melt = cfg.meltChancePerChunkTick, veg = cfg.vegetationChancePerChunkTick;

        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);

            // --- Scene: grass and flowers everywhere, three oaks and a spruce ---
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("time set 1000"); // early morning: cold enough in winter for snow to stack
            server.runCommand("season set summer");
            server.runCommand("fill -" + R + " -60 -" + R + " " + R + " -60 " + R + " minecraft:short_grass");
            server.runCommand("fill -6 -60 -2 6 -60 2 minecraft:poppy");
            server.runCommand("fill -3 -60 6 3 -59 6 minecraft:tall_grass");
            server.runCommand("place feature minecraft:fancy_oak -6 -60 10");
            server.runCommand("place feature minecraft:oak 4 -60 9");
            server.runCommand("place feature minecraft:oak 9 -60 3");
            server.runCommand("place feature minecraft:spruce -10 -60 2");
            server.runCommand("place feature minecraft:cherry 11 -60 -6"); // untinted leaves
            server.runCommand("tp @p 0 -59 -12 0 8");
            context.waitTicks(40);
            Map<Long, BlockState> before = server.computeOnServer(SeasonalWorldTest::plantMap);
            Counts start = scan(server);
            log("summer start", start);
            context.takeScreenshot("world-0-summer");

            // --- Snowy biomes: frozen outside summer ---
            checkSnowyBiomeRule(server);
            checkHotBiomes(context, server);

            // --- Winter: heavy, fast snowfall ---
            cfg.snowfallChancePerChunkTick = 1f;
            cfg.meltChancePerChunkTick = 0f;
            cfg.vegetationChancePerChunkTick = 0f;
            server.runCommand("season set winter");
            server.runCommand("season skip 4");
            server.runCommand("weather rain");
            context.waitTicks(1600 / Fast.SPEED);
            Counts winter = scan(server);
            log("winter", winter);
            context.takeScreenshot("world-1-winter");
            server.runCommand("tp @p 2 -55 0 30 18"); // look up into the snowy canopies
            context.waitTicks(40);
            context.takeScreenshot("world-1a-winter-leaves");
            server.runCommand("tp @p 4 -58 -10 -60 5"); // look at the cherry tree
            context.waitTicks(40);
            context.takeScreenshot("world-1b-winter-leaves");
            check(winter.snow > 0, "No snow accumulated in winter");
            check(winter.maxLayers >= 2, "Snow never stacked past 1 layer");
            check(winter.plants < start.plants / 3, "Snow didn't bury plants: " + winter.plants);

            // --- New chunks generated mid-winter should match the existing snowpack ---
            server.runCommand("tp @p 3000 -59 0 0 8");
            context.waitTicks(200);
            Counts fresh = server.computeOnServer(s -> count(s, 3000 - 24, 3000 + 24, -24, 24));
            log("new chunks", fresh);
            context.takeScreenshot("world-2-new-chunks-winter");
            check(fresh.snow > 2000, "Freshly generated winter chunks have no snowpack: " + fresh.snow);
            check(fresh.maxLayers >= 2, "Fresh chunks didn't get a matching snow depth: " + fresh.maxLayers);

            // --- Spring while the scene is unloaded; it should catch up on return ---
            // Catch-up replays elapsed time, so let a fast thaw run while we're away.
            cfg.meltChancePerChunkTick = 1f;
            server.runCommand("weather clear");
            server.runCommand("season set spring");
            server.runCommand("season skip 6");
            context.waitTicks(1400 / Fast.SPEED);
            cfg.snowfallChancePerChunkTick = 0f;
            server.runCommand("tp @p 0 -59 -12 0 8");
            context.waitTicks(100);
            cfg.meltChancePerChunkTick = melt;
            Counts reloaded = scan(server);
            log("reloaded", reloaded);
            context.takeScreenshot("world-3-spring-reloaded");
            check(reloaded.snow < winter.snow / 20, "Unloaded chunks stayed snowy after reload: " + reloaded.snow);

            // --- Spring regrowth: the same plants come back in the same places ---
            cfg.vegetationChancePerChunkTick = 1f;
            context.waitTicks(1200 / Fast.SPEED);
            Map<Long, BlockState> after = server.computeOnServer(SeasonalWorldTest::plantMap);
            int same = 0;
            for (Map.Entry<Long, BlockState> e : before.entrySet()) {
                BlockState now = after.get(e.getKey());
                if (now != null && now.getBlock() == e.getValue().getBlock()) same++;
            }
            int moved = 0;
            for (Long p : after.keySet()) if (!before.containsKey(p)) moved++;
            Counts spring = scan(server);
            log("spring", spring);
            System.out.printf("[SeasonsTest] regrowth: %d/%d original plants back in place, %d new spots%n",
                    same, before.size(), moved);
            context.takeScreenshot("world-4-spring");
            check(spring.dirt <= start.dirt, "Grass died to dirt under the snow: " + (spring.dirt - start.dirt));
            check(same >= before.size() * 0.8, "Plants didn't grow back in place: " + same + "/" + before.size());
            check(moved <= before.size() / 20, "Plants grew in new random spots: " + moved);

            // --- Autumn: leaf fall ---
            server.runCommand("season set autumn");
            server.runCommand("season skip 3");
            context.waitTicks(2400 / Fast.SPEED);
            Counts autumn = scan(server);
            log("autumn", autumn);
            cfg.vegetationChancePerChunkTick = veg;
            context.waitTicks(100);
            context.takeScreenshot("world-5-autumn");
            check(autumn.litter > 0, "No leaf litter fell in autumn");
        } finally {
            cfg.snowfallChancePerChunkTick = snowfall;
            cfg.meltChancePerChunkTick = melt;
            cfg.vegetationChancePerChunkTick = veg;
        }
    }

    /** Snowy plains (base 0.0) must sit below freezing in spring/autumn/winter and thaw in midsummer. */
    private static void checkSnowyBiomeRule(TestServerContext server) {
        String[][] cases = {{"spring", "1"}, {"spring", "7"}, {"autumn", "0"}, {"autumn", "6"}, {"winter", "4"}, {"summer", "4"}};
        for (String[] c : cases) {
            server.runCommand("season set " + c[0]);
            if (!c[1].equals("0")) server.runCommand("season skip " + c[1]);
            float t = server.computeOnServer(s -> 0.0f + SeasonCalendar.offsetFor(0.0f));
            System.out.printf("[SeasonsTest] snowy plains in %s +%s days: %.3f%n", c[0], c[1], t);
            boolean frozen = t < 0.15f;
            check(c[0].equals("summer") != frozen, "Snowy biome rule broken in " + c[0] + ": " + t);
        }
    }

    /**
     * Deserts, savannas and badlands (base 2.0) follow their own targets: about 55°F on a
     * mid-winter afternoon and 100°F mid-summer, not vanilla's 115°F all year.
     */
    private static void checkHotBiomes(ClientGameTestContext context, TestServerContext server) {
        String[][] cases = {{"winter", "55"}, {"summer", "100"}};
        for (String[] c : cases) {
            server.runCommand("season set " + c[0]);
            server.runCommand("season skip 4");
            server.runCommand("time set 8000"); // the warmest part of the day
            context.waitTicks(2);
            float[] f = server.computeOnServer(s -> new float[]{
                    toF(SeasonCalendar.climateBase(2.0f) + SeasonCalendar.offsetFor(2.0f)),
                    toF(SeasonCalendar.climateBase(0.95f) + SeasonCalendar.offsetFor(0.95f)),
                    toF(SeasonCalendar.climateBase(0.8f) + SeasonCalendar.offsetFor(0.8f))});
            System.out.printf("[SeasonsTest] mid-%s afternoon: desert/savanna %.1f°F, jungle %.1f°F, plains %.1f°F%n", c[0], f[0], f[1], f[2]);
            float want = Float.parseFloat(c[1]);
            check(Math.abs(f[0] - want) < 2f, "Hot biome mid-" + c[0] + " should be about " + want + "°F: " + f[0]);
        }
        server.runCommand("time set 1000");
    }

    private static float toF(float temperature) {
        return SeasonCalendar.toCelsius(temperature) * 9f / 5f + 32f;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private record Counts(int snow, int maxLayers, int plants, int flowers, int litter, int litterSegments, int dirt) {}

    private static Counts scan(TestServerContext server) {
        return server.computeOnServer(s -> count(s, -R - 4, R + 4, -R - 4, R + 4));
    }

    private static Map<Long, BlockState> plantMap(MinecraftServer server) {
        Map<Long, BlockState> map = new HashMap<>();
        var level = server.overworld();
        for (BlockPos p : BlockPos.betweenClosed(-R, -60, -R, R, -60, R)) {
            BlockState s = level.getBlockState(p);
            if (s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(BlockTags.SMALL_FLOWERS)) map.put(p.asLong(), s);
        }
        return map;
    }

    private static Counts count(MinecraftServer server, int x0, int x1, int z0, int z1) {
        var level = server.overworld();
        int snow = 0, maxLayers = 0, plants = 0, flowers = 0, litter = 0, segments = 0, dirt = 0;
        for (BlockPos p : BlockPos.betweenClosed(x0, -61, z0, x1, -40, z1)) {
            BlockState s = level.getBlockState(p);
            if (s.is(Blocks.SNOW)) {
                snow++;
                maxLayers = Math.max(maxLayers, s.getValue(SnowLayerBlock.LAYERS));
            } else if (s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(BlockTags.SMALL_FLOWERS)
                    || s.is(Blocks.WILDFLOWERS)) {
                plants++;
                if (!s.is(Blocks.SHORT_GRASS) && !s.is(Blocks.TALL_GRASS)) flowers++;
            } else if (s.is(Blocks.DIRT) && p.getY() == -61) {
                dirt++;
            } else if (s.is(Blocks.LEAF_LITTER)) {
                litter++;
                segments += s.getValue(SegmentableBlock.AMOUNT);
            }
        }
        return new Counts(snow, maxLayers, plants, flowers, litter, segments, dirt);
    }

    private static void log(String stage, Counts c) {
        System.out.printf("[SeasonsTest] %-12s snow=%d maxLayers=%d plants=%d flowers=%d litter=%d (segments %d) deadGrass=%d%n",
                stage, c.snow, c.maxLayers, c.plants, c.flowers, c.litter, c.litterSegments, c.dirt);
    }
}
