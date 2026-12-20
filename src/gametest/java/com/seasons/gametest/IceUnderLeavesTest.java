package com.seasons.gametest;

import com.seasons.config.SeasonsConfig;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * Water under tree leaves freezes in winter like open water, both in loaded chunks and in
 * chunks catching up when they load, and thaws again in spring.
 */
public class IceUnderLeavesTest implements FabricClientGameTest {
    private static final int GROUND = -61, FAR = 3000;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        Fast.enable();
        SeasonsConfig cfg = SeasonsConfig.get();
        float snowfall = cfg.snowfallChancePerChunkTick, melt = cfg.meltChancePerChunkTick, veg = cfg.vegetationChancePerChunkTick;
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            cfg.snowfallChancePerChunkTick = 0f; // just the ice
            cfg.vegetationChancePerChunkTick = 0f;
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamerule max_block_modifications 10000000");
            server.runCommand("weather clear");
            server.runCommand("season set summer");
            server.runCommand("season skip 4");

            // A pond under leaves far away, built in summer and left to catch up later.
            server.runCommand("tp @p " + FAR + " -50 -10 0 30");
            context.waitTicks(100);
            pond(server, FAR + 12, true);
            context.waitTicks(20);

            // An open pond and a pond under leaves here.
            server.runCommand("tp @p 9 -50 0 0 40");
            context.waitTicks(200);
            pond(server, 0, false);
            pond(server, 12, true);

            // Midwinter night.
            server.runCommand("season set winter");
            server.runCommand("season skip 4");
            server.runCommand("time set 18000");
            context.waitTicks(1200);
            int[] near = server.computeOnServer(s -> new int[]{ice(s.overworld(), 0), ice(s.overworld(), 12)});
            System.out.printf("[SeasonsTest] ice: open pond %d/49, pond under leaves %d/49%n", near[0], near[1]);
            context.takeScreenshot("ice-under-leaves-winter");
            check(near[0] > 10, "The open pond didn't freeze: " + near[0]);
            check(near[1] > 10, "The pond under leaves didn't freeze: " + near[1]);

            // The far pond catches up when its chunk loads again.
            server.runCommand("tp @p " + FAR + " -50 -10 0 30");
            context.waitTicks(200);
            int far = server.computeOnServer(s -> ice(s.overworld(), FAR + 12));
            System.out.printf("[SeasonsTest] ice: far pond under leaves after catch-up %d/49%n", far);
            check(far > 10, "The far pond under leaves didn't freeze on catch-up: " + far);

            // Spring: it thaws again.
            server.runCommand("tp @p 9 -50 0 0 40");
            cfg.meltChancePerChunkTick = 1f;
            server.runCommand("season set summer");
            server.runCommand("season skip 4");
            server.runCommand("time set 6000");
            context.waitTicks(1200);
            int[] thawed = server.computeOnServer(s -> new int[]{ice(s.overworld(), 0), ice(s.overworld(), 12)});
            System.out.printf("[SeasonsTest] ice: summer open pond %d/49, pond under leaves %d/49%n", thawed[0], thawed[1]);
            check(thawed[0] <= near[0] / 4, "The open pond didn't thaw: " + thawed[0]);
            check(thawed[1] < near[1], "The pond under leaves didn't thaw: " + thawed[1]);
        } finally {
            cfg.snowfallChancePerChunkTick = snowfall;
            cfg.meltChancePerChunkTick = melt;
            cfg.vegetationChancePerChunkTick = veg;
        }
    }

    /** A 7x7 pond at x..x+6, z 10..16, with a layer of oak leaves 5 blocks above it if {@code leaves}. */
    private static void pond(TestServerContext server, int x, boolean leaves) {
        server.runCommand("fill " + x + " " + GROUND + " 10 " + (x + 6) + " " + GROUND + " 16 minecraft:water");
        if (leaves) {
            server.runCommand("fill " + (x - 1) + " " + (GROUND + 5) + " 9 " + (x + 7) + " " + (GROUND + 5) + " 17 minecraft:oak_leaves[persistent=true]");
        }
    }

    private static int ice(ServerLevel level, int x) {
        return count(level, Blocks.ICE, x, x + 6, GROUND, GROUND, 10, 16);
    }

    private static int count(ServerLevel level, Block block, int x0, int x1, int y0, int y1, int z0, int z1) {
        int n = 0;
        for (BlockPos p : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) if (level.getBlockState(p).is(block)) n++;
        return n;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
