package com.seasons.gametest;

import com.seasons.config.SeasonsConfig;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import com.seasons.world.SeasonalWorldTicker;
import com.seasons.world.Temperature;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Melting behavior:
 * <ul>
 *   <li>Just above freezing, snow in an open field starts melting while snow under a roof
 *       doesn't.</li>
 *   <li>A shallow (1-deep) frozen pond thaws from its edges inward, and melts completely.</li>
 * </ul>
 */
public class MeltTest implements FabricClientGameTest {
    // Shallow pond: ice in place of the grass layer, sitting directly on dirt.
    private static final int PX0 = 24, PX1 = 32, PZ0 = -4, PZ1 = 4, POND_Y = -61;
    // Open snow field and pillar-shaded snow.
    private static final int OX0 = -20, OX1 = -12, SX0 = -44, SX1 = -36, Z0 = -4, Z1 = 4, SNOW_Y = -60;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        Fast.enable();
        SeasonsConfig cfg = SeasonsConfig.get();
        float melt = cfg.meltChancePerChunkTick, snowfall = cfg.snowfallChancePerChunkTick, veg = cfg.vegetationChancePerChunkTick;
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(80);
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("weather clear");
            cfg.snowfallChancePerChunkTick = 0f;
            cfg.vegetationChancePerChunkTick = 0f;
            cfg.meltChancePerChunkTick = 0f;

            server.runCommand(String.format("fill %d %d %d %d %d %d minecraft:ice", PX0, POND_Y, PZ0, PX1, POND_Y, PZ1));
            server.runCommand(String.format("fill %d %d %d %d %d %d minecraft:snow[layers=3]", OX0, SNOW_Y, Z0, OX1, SNOW_Y, Z1));
            server.runCommand(String.format("fill %d %d %d %d %d %d minecraft:snow[layers=3]", SX0, SNOW_Y, Z0, SX1, SNOW_Y, Z1));
            // A roof over the shaded patch (reaching past it so every 3x3 above the snow is covered).
            server.runCommand(String.format("fill %d %d %d %d %d %d minecraft:stone", SX0 - 2, SNOW_Y + 3, Z0 - 2, SX1 + 2, SNOW_Y + 3, Z1 + 2));
            context.waitTicks(20);
            int openStart = server.computeOnServer(s -> snowLayers(s, OX0, OX1));
            int shadeStart = server.computeOnServer(s -> snowLayers(s, SX0, SX1));
            int pondStart = server.computeOnServer(MeltTest::pondIce);

            // --- Just above freezing: only the open field should start melting ---
            // Late winter, when afternoons climb back to about freezing: find a day and time of
            // day when plains air is a hair above it.
            BlockPos openPos = new BlockPos((OX0 + OX1) / 2, SNOW_Y, 1);
            BlockPos shadePos = new BlockPos(SX0 + 1, SNOW_Y, 1);
            int bestTime = -1, bestDay = -1;
            float bestWarmth = 0;
            for (int day = 4; day <= 7 && bestTime < 0; day++) {
                server.runCommand("season set winter");
                server.runCommand("season skip " + day);
                for (int t = 0; t < 24000; t += 100) {
                    server.runCommand("time set " + t);
                    context.waitTicks(1);
                    float w = server.computeOnServer(sv -> Temperature.at(sv.overworld(), openPos) - Temperature.FREEZING);
                    if (w > 0f && w < 0.015f && (bestTime < 0 || Math.abs(w - 0.008f) < Math.abs(bestWarmth - 0.008f))) {
                        bestTime = t;
                        bestDay = day;
                        bestWarmth = w;
                    }
                }
            }
            check(bestTime >= 0, "Couldn't find a time of day just above freezing");
            server.runCommand("season set winter");
            server.runCommand("season skip " + bestDay);
            server.runCommand("time set " + bestTime);
            context.waitTicks(1);
            float openness = server.computeOnServer(sv -> SeasonalWorldTicker.openness(sv.overworld(), openPos));
            float shadeOpenness = server.computeOnServer(sv -> SeasonalWorldTicker.openness(sv.overworld(), shadePos));
            System.out.printf("[SeasonsTest] near-freezing time %d: air warmth %+.3f, openness open=%.2f shaded=%.2f%n",
                    bestTime, bestWarmth, openness, shadeOpenness);
            cfg.meltChancePerChunkTick = 1f;
            context.waitTicks(600 / Fast.SPEED);
            int openCool = server.computeOnServer(s -> snowLayers(s, OX0, OX1));
            int shadeCool = server.computeOnServer(s -> snowLayers(s, SX0, SX1));
            System.out.printf("[SeasonsTest] near freezing: open snow %d -> %d layers, shaded %d -> %d%n",
                    openStart, openCool, shadeStart, shadeCool);
            check(openCool < openStart, "Open-field snow didn't start melting near freezing");
            check(shadeCool == shadeStart, "Shaded snow melted even though only open ground is warm enough");

            // --- Warmer: pond thaws from the edges in ---
            server.runCommand("season skip 6");
            server.runCommand("time set 6000");
            boolean centerFrozenWhileEdgesMelt = false;
            int pondNow = pondStart;
            // Looked at often: at this speed, the half-melted moment is over quickly.
            for (int i = 0; i < 400 && pondNow > 0; i++) {
                context.waitTicks(5);
                pondNow = server.computeOnServer(MeltTest::pondIce);
                boolean center = server.computeOnServer(s -> s.overworld()
                        .getBlockState(new BlockPos((PX0 + PX1) / 2, POND_Y, (PZ0 + PZ1) / 2)).is(Blocks.ICE));
                if (pondNow < pondStart && pondNow > 0 && center) centerFrozenWhileEdgesMelt = true;
                if (i == 39) context.takeScreenshot("melt-pond-partial");
            }
            int openWarm = server.computeOnServer(s -> snowLayers(s, OX0, OX1));
            int shadeWarm = server.computeOnServer(s -> snowLayers(s, SX0, SX1));
            System.out.printf("[SeasonsTest] warm: pond ice %d -> %d (center held while edges melted: %b), open snow %d, shaded snow %d%n",
                    pondStart, pondNow, centerFrozenWhileEdgesMelt, openWarm, shadeWarm);
            check(centerFrozenWhileEdgesMelt, "Pond didn't melt from the edges inward");
            check(pondNow == 0, "Shallow pond ice didn't fully melt: " + pondNow + " left");
            check(openWarm <= shadeWarm, "Open snow should melt at least as fast as shaded snow");
        } finally {
            cfg.meltChancePerChunkTick = melt;
            cfg.snowfallChancePerChunkTick = snowfall;
            cfg.vegetationChancePerChunkTick = veg;
        }
    }

    private static int snowLayers(MinecraftServer server, int x0, int x1) {
        int total = 0;
        for (BlockPos p : BlockPos.betweenClosed(x0, SNOW_Y, Z0, x1, SNOW_Y, Z1)) {
            BlockState s = server.overworld().getBlockState(p);
            if (s.is(Blocks.SNOW)) total += s.getValue(SnowLayerBlock.LAYERS);
        }
        return total;
    }

    private static int pondIce(MinecraftServer server) {
        int ice = 0;
        for (BlockPos p : BlockPos.betweenClosed(PX0, POND_Y, PZ0, PX1, POND_Y, PZ1)) {
            if (server.overworld().getBlockState(p).is(Blocks.ICE)) ice++;
        }
        return ice;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
