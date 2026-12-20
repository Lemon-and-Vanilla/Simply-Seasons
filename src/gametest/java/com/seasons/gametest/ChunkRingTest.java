package com.seasons.gametest;

import com.seasons.config.SeasonsConfig;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.List;

/**
 * Chunks between the simulation distance and the render distance report a ticking status, but
 * the game only random-ticks chunks within the simulation distance. So they don't melt or snow
 * live, and must be caught up when the player moves closer and they start ticking for real.
 * Otherwise a season change leaves rings and strips of old snow or ice as you walk.
 */
public class ChunkRingTest implements FabricClientGameTest {
    private static final int GROUND = -61;
    private static final int REACH = 10;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        Fast.enable();
        SeasonsConfig cfg = SeasonsConfig.get();
        float melt = cfg.meltChancePerChunkTick, snowfall = cfg.snowfallChancePerChunkTick, veg = cfg.vegetationChancePerChunkTick;
        int sim = context.computeOnClient(c -> c.options.simulationDistance().get());
        int view = context.computeOnClient(c -> c.options.renderDistance().get());
        context.runOnClient(c -> {
            c.options.simulationDistance().set(5);
            c.options.renderDistance().set(8);
        });
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            cfg.meltChancePerChunkTick = 1f;
            cfg.snowfallChancePerChunkTick = 0f;
            cfg.vegetationChancePerChunkTick = 0f;
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("weather clear");
            server.runCommand("time set 6000");
            server.runCommand("season set winter");
            server.runCommand("tp @p 8 -60 8");
            context.waitTicks(100);

            // Snow everywhere around, then summer.
            server.runOnServer(s -> {
                var level = s.overworld();
                var snow = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 2);
                BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                for (int x = -REACH * 16; x < (REACH + 1) * 16; x++) {
                    for (int z = -REACH * 16; z < (REACH + 1) * 16; z++) {
                        pos.set(x, GROUND + 1, z);
                        if (level.getBlockState(pos).isAir()) level.setBlock(pos, snow, 2);
                    }
                }
            });
            server.runCommand("season set summer");
            server.runCommand("season skip 3");
            Census before = server.computeOnServer(ChunkRingTest::census);
            for (int waited = 0; waited < 3000 && before.tickingSnow >= 0.02; waited += 100) {
                context.waitTicks(100);
                before = server.computeOnServer(ChunkRingTest::census);
            }
            int simulation = server.computeOnServer(s -> s.getPlayerList().getSimulationDistance());
            System.out.printf("[SeasonsTest] ring: simulation distance %d; before moving, ticked chunks %d with %.1f%% snow; ticking-status but unticked chunks %d with %.1f%% snow%n",
                    simulation, before.ticking(), before.tickingSnow() * 100, before.ring().size(), before.ringSnow() * 100);
            check(before.ticking() > 0 && !before.ring().isEmpty(), "No ticking chunks or no outer ring found");
            check(before.tickingSnow() < 0.02, "Live chunks didn't melt in summer: " + before.tickingSnow());
            check(before.ringSnow() > 0.5, "The outer ring melted without ticking, so this test can't see the bug: " + before.ringSnow());

            // Move three chunks east: part of the old ring now ticks for real.
            server.runCommand("tp @p 56 -60 8");
            context.waitTicks(30);
            List<Long> ring = before.ring();
            double[] after = server.computeOnServer(s -> ringNow(s, ring));
            context.takeScreenshot("ring-after-moving");
            System.out.printf("[SeasonsTest] ring: after moving, %d of those chunks are now ticked, with %.1f%% snow%n", (int) after[0], after[1] * 100);
            check(after[0] > 0, "None of the old ring started ticking after moving");
            check(after[1] < 0.02, "Chunks that came within simulation distance weren't caught up: " + after[1] * 100 + "% snow");
        } finally {
            cfg.meltChancePerChunkTick = melt;
            cfg.snowfallChancePerChunkTick = snowfall;
            cfg.vegetationChancePerChunkTick = veg;
            context.runOnClient(c -> {
                c.options.simulationDistance().set(sim);
                c.options.renderDistance().set(view);
            });
        }
    }

    private record Census(int ticking, double tickingSnow, List<Long> ring, double ringSnow) {}

    private static Census census(MinecraftServer server) {
        var level = server.overworld();
        int ticking = 0, tickingSnowy = 0, ringSnowy = 0;
        List<Long> ring = new ArrayList<>();
        for (int cx = -REACH; cx <= REACH; cx++) {
            for (int cz = -REACH; cz <= REACH; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                if (reallyTicking(level, chunk)) {
                    ticking++;
                    tickingSnowy += snowyColumns(chunk);
                } else if (chunk.getFullStatus().isOrAfter(FullChunkStatus.BLOCK_TICKING)) {
                    ring.add(ChunkPos.pack(cx, cz));
                    ringSnowy += snowyColumns(chunk);
                }
            }
        }
        return new Census(ticking, tickingSnowy / (256.0 * Math.max(1, ticking)), ring, ringSnowy / (256.0 * Math.max(1, ring.size())));
    }

    /** How many of the old ring chunks tick now, and the share of their columns with snow. */
    private static double[] ringNow(MinecraftServer server, List<Long> ring) {
        var level = server.overworld();
        int n = 0, snowy = 0;
        for (long key : ring) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
            if (chunk == null || !reallyTicking(level, chunk)) continue;
            n++;
            snowy += snowyColumns(chunk);
        }
        return new double[] {n, snowy / (256.0 * Math.max(1, n))};
    }

    /** Whether the game random-ticks this chunk: within the simulation distance. */
    private static boolean reallyTicking(ServerLevel level, LevelChunk chunk) {
        return level.isPositionEntityTicking(chunk.getPos().getWorldPosition());
    }

    private static int snowyColumns(LevelChunk chunk) {
        int n = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                if (chunk.getBlockState(pos.set(x0 + x, GROUND + 1, z0 + z)).is(Blocks.SNOW)) n++;
            }
        }
        return n;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
