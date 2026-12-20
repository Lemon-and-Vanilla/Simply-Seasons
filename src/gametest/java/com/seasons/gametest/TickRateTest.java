package com.seasons.gametest;

import com.seasons.config.SeasonsConfig;
import com.seasons.world.SeasonalWorldTicker;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * /season tickrate: snow piles up about that many times as fast, the rate is saved to the config,
 * and it survives /season set (which re-applies the config).
 */
public class TickRateTest implements FabricClientGameTest {
    private static final int GROUND = -61;
    private static final int R = 40;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("time set 1000");
            server.runCommand("tp @p 0 -50 0");
            server.runCommand("season set winter");
            server.runCommand("season skip 4");
            server.runCommand("weather rain");
            context.waitTicks(20);

            server.runCommand("season tickrate 1");
            int normal = snowAfter(context, server, 100);
            server.runCommand("season tickrate 10");
            server.runCommand("season set winter"); // re-applies the config: the rate must stick
            server.runCommand("season skip 4");
            int rate = server.computeOnServer(s -> SeasonalWorldTicker.tickRate());
            int saved = SeasonsConfig.get().worldTickRate;
            int fast = snowAfter(context, server, 100);
            server.runCommand("season tickrate 1");
            System.out.printf("[SeasonsTest] tickrate: layers in 100 ticks at 1x %d, at 10x %d; rate after /season set %d, saved %d%n",
                    normal, fast, rate, saved);
            check(rate == 10 && saved == 10, "Tick rate didn't stick: live " + rate + ", saved " + saved);
            check(normal > 0, "No snow fell at the normal rate");
            check(fast > normal * 4, "10x tick rate didn't speed up snowfall enough: " + normal + " -> " + fast);
            check(SeasonalWorldTicker.tickRate() == 1, "Couldn't set the rate back to 1");
        }
    }

    /** Clears the snow around the player, waits, and counts the snow layers that fell. */
    private static int snowAfter(ClientGameTestContext context, TestServerContext server, int ticks) {
        server.runCommand("fill " + -R + " " + (GROUND + 1) + " " + -R + " " + R + " " + (GROUND + 4) + " " + R + " air replace minecraft:snow");
        context.waitTicks(ticks);
        return server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            int layers = 0;
            for (int x = -R; x <= R; x++) {
                for (int z = -R; z <= R; z++) {
                    for (int y = GROUND + 1; y <= GROUND + 4; y++) {
                        BlockState state = level.getBlockState(new BlockPos(x, y, z));
                        if (state.is(Blocks.SNOW)) layers += state.getValue(SnowLayerBlock.LAYERS);
                    }
                }
            }
            return layers;
        });
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
