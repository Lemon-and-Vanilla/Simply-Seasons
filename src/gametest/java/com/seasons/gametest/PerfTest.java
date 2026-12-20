package com.seasons.gametest;

import com.seasons.season.SeasonCalendar;
import com.seasons.season.WeatherHistory;
import com.seasons.world.SeasonalWorldTicker;
import com.seasons.world.SnowCatchUp;
import com.seasons.world.Temperature;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A benchmark, not a test: times the mod's hot paths on a normal world and prints the numbers.
 * Only runs when asked for by name: {@code ./gradlew runClientGameTest -Ptests=PerfTest}.
 */
public class PerfTest implements FabricClientGameTest {
    private static final int CHUNK_RADIUS = 8;
    private static final int LOOKUPS = 300_000;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!System.getProperty("seasons.tests", "").contains("PerfTest")) return;
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(s -> s.setSeed("seasons-snow-edge")).create()) {
            TestServerContext server = world.getServer();
            context.runOnClient(c -> c.options.renderDistance().set(12));
            context.waitTicks(100);
            server.runCommand("gamemode spectator @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("weather clear");
            server.runCommand("time set 6000");
            server.runCommand("season set summer");
            server.runCommand("season skip 4");
            context.waitTicks(300);
            for (int i = 0; i < 100 && server.computeOnServer(SnowCatchUp::pendingOverworld) > 0; i++) context.waitTicks(20);

            report("server Temperature.at", server.computeOnServer(PerfTest::temperatureLookups), "ns/lookup");
            report("client leaf tint", context.computeOnClient(PerfTest::leafTint), "ns/leaf");
            report("client grass color", context.computeOnClient(PerfTest::grassColor), "ns/lookup");

            report("chunk tick, summer, clear", server.computeOnServer(s -> chunkTicks(s, 600)), "ns/chunk tick");

            server.runCommand("season set winter");
            server.runCommand("season skip 4");
            server.runCommand("weather rain");
            context.waitTicks(200);
            report("chunk tick, winter storm", server.computeOnServer(s -> chunkTicks(s, 600)), "ns/chunk tick");
            // Let the snow pile up, then time the storm again on a snowy world.
            SeasonalWorldTicker.speedForTests = 64;
            context.waitTicks(400);
            SeasonalWorldTicker.speedForTests = 1;
            report("chunk tick, winter storm, snowy", server.computeOnServer(s -> chunkTicks(s, 600)), "ns/chunk tick");

            server.runCommand("weather clear");
            server.runCommand("season set spring");
            server.runCommand("season skip 2");
            context.waitTicks(200);
            report("chunk tick, spring thaw", server.computeOnServer(s -> chunkTicks(s, 600)), "ns/chunk tick");

            // Catch-up: new chunks replaying a full year of weather (one storm all year long).
            server.runOnServer(s -> {
                WeatherHistory history = WeatherHistory.get(s);
                long year = (long) SeasonCalendar.daysPerSeason() * 4L * SeasonCalendar.TICKS_PER_DAY;
                history.seedPastStorm(history.earliest(), SeasonCalendar.calendarTime() - (s.overworld().getGameTime() - history.earliest()), year);
            });
            for (int trip = 0; trip < 2; trip++) {
                long nanos = SnowCatchUp.replayNanos;
                int chunks = SnowCatchUp.replayChunks;
                server.runCommand("tp @p " + (3000 + trip * 1500) + " 200 3000");
                context.waitTicks(100);
                int ticks = 100;
                for (; ticks < 6000 && server.computeOnServer(SnowCatchUp::pendingReadyOverworld) > 0; ticks += 10) context.waitTicks(10);
                int done = SnowCatchUp.replayChunks - chunks;
                System.out.printf("[SeasonsPerf] %-34s %8.3f ms/chunk  (%d chunks, caught up after %d ticks)%n",
                        "catch-up, year of history #" + (trip + 1), (SnowCatchUp.replayNanos - nanos) / 1e6 / Math.max(1, done), done, ticks);
            }
        }
    }

    private static void report(String what, double value, String unit) {
        System.out.printf("[SeasonsPerf] %-34s %8.1f %s%n", what, value, unit);
    }

    private static List<LevelChunk> chunksAroundPlayer(ServerLevel level) {
        BlockPos center = level.players().isEmpty() ? BlockPos.ZERO : level.players().getFirst().blockPosition();
        List<LevelChunk> chunks = new ArrayList<>();
        for (int dx = -CHUNK_RADIUS; dx <= CHUNK_RADIUS; dx++) {
            for (int dz = -CHUNK_RADIUS; dz <= CHUNK_RADIUS; dz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow((center.getX() >> 4) + dx, (center.getZ() >> 4) + dz);
                if (chunk != null) chunks.add(chunk);
            }
        }
        return chunks;
    }

    /** Average time of one seasonal chunk tick, over every chunk near the player. */
    private static double chunkTicks(MinecraftServer server, int rounds) {
        ServerLevel level = server.overworld();
        List<LevelChunk> chunks = chunksAroundPlayer(level);
        for (int r = 0; r < rounds / 4; r++) for (LevelChunk chunk : chunks) SeasonalWorldTicker.tickChunk(level, chunk);
        long start = System.nanoTime();
        for (int r = 0; r < rounds; r++) for (LevelChunk chunk : chunks) SeasonalWorldTicker.tickChunk(level, chunk);
        return (System.nanoTime() - start) / (double) (rounds * Math.max(1, chunks.size()));
    }

    private static BlockPos[] surfaceSpots(net.minecraft.world.level.Level level, BlockPos center, int count) {
        Random random = new Random(42);
        BlockPos[] spots = new BlockPos[count];
        for (int i = 0; i < count; i++) {
            int x = center.getX() + random.nextInt(193) - 96, z = center.getZ() + random.nextInt(193) - 96;
            spots[i] = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), z);
        }
        return spots;
    }

    private static double temperatureLookups(MinecraftServer server) {
        ServerLevel level = server.overworld();
        BlockPos[] spots = surfaceSpots(level, level.players().getFirst().blockPosition(), 4096);
        float sum = 0f;
        for (int i = 0; i < LOOKUPS / 4; i++) sum += Temperature.at(level, spots[i & 4095]);
        long start = System.nanoTime();
        for (int i = 0; i < LOOKUPS; i++) sum += Temperature.at(level, spots[i & 4095]);
        long nanos = System.nanoTime() - start;
        if (Float.isNaN(sum)) throw new AssertionError("NaN temperature");
        return nanos / (double) LOOKUPS;
    }

    /** The tint of an oak leaf block, as chunk meshing asks for it. */
    private static double leafTint(Minecraft client) {
        ClientLevel level = client.level;
        BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState();
        BlockTintSource tint = client.getBlockColors().getTintSource(leaves, 0);
        BlockPos[] spots = surfaceSpots(level, client.player.blockPosition(), 4096);
        int sum = 0;
        for (int i = 0; i < LOOKUPS / 4; i++) sum += tint.colorInWorld(leaves, level, spots[i & 4095]);
        long start = System.nanoTime();
        for (int i = 0; i < LOOKUPS; i++) sum += tint.colorInWorld(leaves, level, spots[i & 4095]);
        long nanos = System.nanoTime() - start;
        if (sum == 42) System.out.print("");
        return nanos / (double) LOOKUPS;
    }

    /** A biome's grass color, which vanilla averages over the biomes around every grass block. */
    private static double grassColor(Minecraft client) {
        ClientLevel level = client.level;
        Biome biome = level.getBiome(client.player.blockPosition()).value();
        int sum = 0;
        for (int i = 0; i < LOOKUPS; i++) sum += biome.getGrassColor(i & 255, i >> 8);
        long start = System.nanoTime();
        for (int i = 0; i < LOOKUPS * 4; i++) sum += biome.getGrassColor(i & 255, i >> 8);
        long nanos = System.nanoTime() - start;
        if (sum == 42) System.out.print("");
        return nanos / (double) (LOOKUPS * 4);
    }
}
