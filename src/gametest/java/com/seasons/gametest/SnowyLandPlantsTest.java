package com.seasons.gametest;

import com.seasons.config.SeasonsConfig;
import com.seasons.world.BuriedPlants;
import com.seasons.world.Temperature;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;

import java.util.Optional;

/** Grass buried by snow in naturally snowy land, whose summers peak at 7 C, comes back in summer, also after the world was closed. */
public class SnowyLandPlantsTest implements FabricClientGameTest {
    private static final int Y = -60, R = 6, ALL = (2 * R + 1) * (2 * R + 1);

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        Fast.enable();
        SeasonsConfig cfg = SeasonsConfig.get();
        boolean growth = cfg.randomSpringGrowth;
        cfg.randomSpringGrowth = false; // so all grass seen is what was buried
        TestWorldSave save;
        try {
            try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(s -> s.updateDimensions((registries, dimensions) -> {
                FlatLevelGeneratorSettings flat = FlatLevelGeneratorSettings.getDefault(registries.lookupOrThrow(Registries.BIOME),
                        registries.lookupOrThrow(Registries.STRUCTURE_SET), registries.lookupOrThrow(Registries.PLACED_FEATURE));
                return dimensions.replaceOverworldGenerator(registries, new FlatLevelSource(flat.withBiomeAndLayers(flat.getLayersInfo(),
                        Optional.of(HolderSet.empty()), registries.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.SNOWY_TAIGA))));
            })).create()) {
                save = world.getWorldSave();
                TestServerContext server = world.getServer();
                context.waitTicks(60);
                for (String command : new String[] {"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "gamerule random_tick_speed 0",
                        "gamerule spawn_mobs false", "tp @p 0 -50 0", "time set 6000", "season set winter", "season skip 3", "weather clear",
                        "fill " + -R + " " + Y + " " + -R + " " + R + " " + Y + " " + R + " minecraft:short_grass", "weather rain"}) server.runCommand(command);
                for (int i = 0; i < 240 && server.computeOnServer(SnowyLandPlantsTest::grass) > 0; i++) context.waitTicks(50);
                int left = server.computeOnServer(SnowyLandPlantsTest::grass), kept = server.computeOnServer(SnowyLandPlantsTest::remembered);
                System.out.printf("[SeasonsTest] snowy land, winter: %d of %d grass left, %d remembered%n", left, ALL, kept);
                check(left == 0 && kept == ALL, "The snow didn't bury the grass");
                server.runCommand("weather clear");
            }
            try (TestSingleplayerContext world = save.open()) {
                TestServerContext server = world.getServer();
                context.waitTicks(60);
                check(server.computeOnServer(SnowyLandPlantsTest::remembered) == ALL, "The buried grass was forgotten when the world closed");
                for (String command : new String[] {"season set summer", "season skip 4", "time set 6000"}) server.runCommand(command);
                for (int i = 0; i < 80 && server.computeOnServer(SnowyLandPlantsTest::grass) < ALL; i++) context.waitTicks(50);
                int back = server.computeOnServer(SnowyLandPlantsTest::grass);
                float warm = server.computeOnServer(s -> Temperature.celsiusAt(s.overworld(), new BlockPos(0, Y, 0)));
                boolean snow = server.computeOnServer(s -> s.overworld().getBlockState(new BlockPos(0, Y, 0)).is(Blocks.SNOW));
                System.out.printf("[SeasonsTest] snowy land, summer: %d of %d grass back at %.1f C, snow left: %b%n", back, ALL, warm, snow);
                check(back >= ALL * 9 / 10, "Buried grass didn't come back: " + back + " of " + ALL);
            }
        } finally {
            cfg.randomSpringGrowth = growth;
        }
    }

    private static int grass(MinecraftServer server) {
        int n = 0;
        for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) if (server.overworld().getBlockState(new BlockPos(x, Y, z)).is(Blocks.SHORT_GRASS)) n++;
        return n;
    }

    private static int remembered(MinecraftServer server) {
        int n = 0;
        for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) {
            BlockPos pos = new BlockPos(x, Y, z);
            if (BuriedPlants.get(server.overworld().getChunkAt(pos)).containsKey(pos.asLong())) n++;
        }
        return n;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
