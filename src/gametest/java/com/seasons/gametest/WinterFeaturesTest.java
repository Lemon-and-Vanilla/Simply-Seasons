package com.seasons.gametest;

import com.seasons.config.SeasonsConfig;
import com.seasons.world.BuriedPlants;
import com.seasons.world.Temperature;
import com.seasons.world.TemperatureBlend;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;

import java.util.List;

/**
 * Winter weather details:
 * <ul>
 *   <li>Temperature blends across biome borders: a river through a desert stays unfrozen while a
 *       river in the plains freezes, and the temperature fades smoothly from desert to plains.</li>
 *   <li>Grass gets dusted with snow early in a storm, and the dusting thaws in spring.</li>
 *   <li>Tall flowers buried by snow leave no item drops and grow back in spring.</li>
 *   <li>Wind blows snow a few blocks in under a porch roof and a leaf canopy, but not into the
 *       middle of the porch or into a closed room, both live and for chunks caught up later.</li>
 *   <li>A blizzard (a winter thunderstorm) piles snow deeper, live and in caught-up chunks.</li>
 *   <li>Fixed-colour leaves (cherry, pale oak, azalea, poplar) have generated snowy textures.</li>
 * </ul>
 */
public class WinterFeaturesTest implements FabricClientGameTest {
    // Superflat: grass at y=-61, open air from -60.
    private static final int GROUND = -61;
    private static final int SCENE = -2000;
    private static final int FAR_PORCH = -2600;
    private static final List<Block> TALL_FLOWERS = List.of(Blocks.SUNFLOWER, Blocks.LILAC, Blocks.ROSE_BUSH, Blocks.PEONY);
    private static final List<BlockState> BUSHES = List.of(
            Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(BlockStateProperties.AGE_3, 3),
            Blocks.AZALEA.defaultBlockState(), Blocks.FLOWERING_AZALEA.defaultBlockState(),
            Blocks.OAK_SAPLING.defaultBlockState(), Blocks.SPRUCE_SAPLING.defaultBlockState(), Blocks.CHERRY_SAPLING.defaultBlockState());
    // Scene extras: a farm, a shallow pond full of seagrass, and a 1-block-high platform.
    private static final int FARM_X = SCENE + 60, FARM_Z = 8;
    private static final int POOL_X = SCENE + 60, POOL_Z = -2;
    private static final int STEP_X = SCENE - 60, STEP_Z = -4;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        Fast.enable();
        SeasonsConfig cfg = SeasonsConfig.get();
        float snowfall = cfg.snowfallChancePerChunkTick, melt = cfg.meltChancePerChunkTick, veg = cfg.vegetationChancePerChunkTick;
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamerule max_block_modifications 10000000");
            server.runCommand("time set 1000"); // early morning: cold enough in winter for snow to stack
            cfg.vegetationChancePerChunkTick = 0f;
            cfg.meltChancePerChunkTick = 0f;

            checkLeafTextures(context);
            checkBiomeBlend(context, server);
            try {
                checkSnowFeatures(context, server, cfg);
            } finally {
                cfg.snowfallChancePerChunkTick = snowfall;
                cfg.meltChancePerChunkTick = melt;
                cfg.vegetationChancePerChunkTick = veg;
            }
        }
    }

    // ------------------------------------------------------------------ leaves

    private static void checkLeafTextures(ClientGameTestContext context) {
        for (String leaf : List.of("cherry_leaves", "pale_oak_leaves", "azalea_leaves", "flowering_azalea_leaves",
                "yellow_poplar_leaves", "red_poplar_leaves", "orange_poplar_leaves")) {
            Identifier id = Identifier.withDefaultNamespace("block/" + leaf + "_seasons_snowy");
            boolean present = context.computeOnClient(client -> !client.getAtlasManager()
                    .getAtlasOrThrow(AtlasIds.BLOCKS).getSprite(id).contents().name()
                    .equals(MissingTextureAtlasSprite.getLocation()));
            check(present, "No generated snowy texture for " + leaf);
        }
        // Leaf textures only a resource pack has (these are in the tests' own resources): whatever
        // their name and colours, but not lights and such that go over the leaves.
        for (String[] extra : new String[][]{{"cherry_leaves_test_holes", "true"}, {"cherry_leaves_test_lights", "false"}}) {
            Identifier id = Identifier.withDefaultNamespace("block/" + extra[0] + "_seasons_snowy");
            boolean present = context.computeOnClient(client -> !client.getAtlasManager()
                    .getAtlasOrThrow(AtlasIds.BLOCKS).getSprite(id).contents().name()
                    .equals(MissingTextureAtlasSprite.getLocation()));
            check(present == Boolean.parseBoolean(extra[1]), "Snowy texture for a resource pack's " + extra[0] + ": " + present);
        }
        System.out.println("[SeasonsTest] snowy textures generated for all 7 fixed-colour leaves, and a resource pack's own");
    }

    // ------------------------------------------------------------------ temperature blend

    private static void checkBiomeBlend(ClientGameTestContext context, TestServerContext server) {
        // A desert with a river through it, and a plains river well away from the desert.
        // Everything within ~70 blocks of the player so it's loaded and ticking.
        server.runCommand("tp @p 2070 -40 0 90 30");
        context.waitTicks(100);
        // Blends read the surface biome near the top of the world, so fill all the way up. The
        // default 256-block blend would need a desert far bigger than the area loaded here, so
        // test the blending itself at 64 blocks.
        int radius = SeasonsConfig.get().temperatureBlendRadius;
        SeasonsConfig.get().temperatureBlendRadius = 64; // /season set re-applies the config
        server.runOnServer(s -> TemperatureBlend.setRadius(64));
        server.runCommand("fillbiome 1960 -64 -60 2080 319 60 minecraft:desert");
        server.runCommand("fillbiome 2014 -64 -60 2025 319 60 minecraft:river");
        server.runCommand("fillbiome 2120 -64 -60 2131 319 60 minecraft:river");
        server.runCommand("fill 2014 " + GROUND + " -20 2025 " + GROUND + " 20 minecraft:water");
        server.runCommand("fill 2120 " + GROUND + " -20 2131 " + GROUND + " 20 minecraft:water");
        server.runOnServer(s -> TemperatureBlend.clearCaches());
        server.runCommand("season set winter");
        server.runCommand("season skip 4");
        context.waitTicks(20);

        float desertRiver = server.computeOnServer(s -> Temperature.at(s.overworld(), new BlockPos(2020, -60, 0)));
        float plainsRiver = server.computeOnServer(s -> Temperature.at(s.overworld(), new BlockPos(2125, -60, 0)));
        float[] line = server.computeOnServer(s -> {
            float[] t = new float[101];
            for (int i = 0; i <= 100; i++) t[i] = Temperature.at(s.overworld(), new BlockPos(2040 + i, -60, 40));
            return t;
        });
        float maxStep = 0f;
        for (int i = 1; i < line.length; i++) maxStep = Math.max(maxStep, Math.abs(line[i] - line[i - 1]));
        System.out.printf("[SeasonsTest] blend: desert river %.3f, plains river %.3f, desert->plains %.3f -> %.3f, max step %.4f/block%n",
                desertRiver, plainsRiver, line[0], line[100], maxStep);
        check(desertRiver > Temperature.FREEZING + 0.1f, "River through the desert is still freezing: " + desertRiver);
        String desertRain = server.computeOnServer(s -> {
            BlockPos sand = new BlockPos(1990, -60, 0);
            net.minecraft.world.level.biome.Biome desert = s.overworld().getBiome(sand).value();
            return desert.getPrecipitationAt(sand, s.overworld().getSeaLevel()) + " (vanilla wet: " + com.seasons.world.DryBiomes.naturallyWet(desert) + ")";
        });
        System.out.println("[SeasonsTest] desert precipitation: " + desertRain);
        check(desertRain.startsWith("RAIN"), "No rain in the desert: " + desertRain);
        check(plainsRiver < Temperature.FREEZING, "Plains river isn't freezing in winter: " + plainsRiver);
        check(line[0] - line[100] > 0.3f, "Desert isn't warmer than the plains: " + line[0] + " vs " + line[100]);
        // Vanilla jumps by ~1.9 here in a single block; blended it fades over ~120 blocks.
        check(maxStep < 0.06f, "Temperature jumps at the desert edge: " + maxStep + " per block");

        // Live freezing follows the blended temperature.
        String diag = server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            BlockPos edge = new BlockPos(2120, GROUND, 0), desertEdge = new BlockPos(2014, GROUND, 0);
            return String.format("plains edge shouldFreeze=%s ticking=%s %s | desert edge shouldFreeze=%s ticking=%s %s",
                    level.getBiome(edge).value().shouldFreeze(level, edge), level.isPositionEntityTicking(edge), level.getBlockState(edge),
                    level.getBiome(desertEdge).value().shouldFreeze(level, desertEdge), level.isPositionEntityTicking(desertEdge),
                    level.getBlockState(desertEdge));
        });
        System.out.println("[SeasonsTest] blend: " + diag);
        context.waitTicks(1500 / Fast.SPEED);
        int[] ice = server.computeOnServer(s -> new int[]{
                countBlocks(s.overworld(), Blocks.ICE, 2014, 2025, GROUND, GROUND, -20, 20),
                countBlocks(s.overworld(), Blocks.ICE, 2120, 2131, GROUND, GROUND, -20, 20)});
        System.out.printf("[SeasonsTest] blend: ice on desert river %d, on plains river %d%n", ice[0], ice[1]);
        context.takeScreenshot("winter-0-desert-river");
        check(ice[0] == 0, "The desert river froze: " + ice[0]);
        check(ice[1] > 10, "The plains river didn't freeze: " + ice[1]);
        // The temperature map (K): the warm desert patch with the cold plains around it.
        server.runCommand("tp @p 2040 -40 0 90 30");
        context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_K);
        context.waitTicks(60);
        check(context.computeOnClient(c -> com.seasons.client.TemperatureMap.isVisible()), "The temperature map didn't open");
        context.takeScreenshot("winter-0b-temperature-map");
        context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_K);
        SeasonsConfig.get().temperatureBlendRadius = radius;
        server.runOnServer(s -> TemperatureBlend.setRadius(radius));
    }

    // ------------------------------------------------------------------ snow

    private static void checkSnowFeatures(ClientGameTestContext context, TestServerContext server, SeasonsConfig cfg) {
        // A second porch far away, unloaded during the storm, to test catch-up of drifts.
        server.runCommand("tp @p " + FAR_PORCH + " -40 0");
        context.waitTicks(100);
        buildPorch(server, FAR_PORCH, 0);
        server.runOnServer(s -> {
            buildFarm(s.overworld(), FAR_PORCH + 10, FARM_Z);
            buildPool(s.overworld(), FAR_PORCH + 10, -16);
        });
        buildStep(server, FAR_PORCH + 20, STEP_Z);
        server.runCommand("tp @p " + SCENE + " -59 -14 0 10");
        context.waitTicks(100);
        buildPorch(server, SCENE + 20, 0);
        // A closed room: stone floor, walls and roof, with air inside at -60..-58.
        server.runCommand("fill " + (SCENE + 40) + " -61 -3 " + (SCENE + 46) + " -57 3 minecraft:stone hollow");
        buildStep(server, STEP_X, STEP_Z);
        // A leaf canopy 4 blocks up.
        server.runCommand("fill " + (SCENE - 30) + " -56 -4 " + (SCENE - 22) + " -56 4 minecraft:oak_leaves[persistent=true]");
        server.runOnServer(s -> {
            ServerLevel level = s.overworld();
            for (int i = 0; i < 16; i++) {
                Block flower = TALL_FLOWERS.get(i % TALL_FLOWERS.size());
                DoublePlantBlock.placeAt(level, flower.defaultBlockState(), new BlockPos(SCENE - 8 + i, -60, -8), Block.UPDATE_CLIENTS);
            }
            for (int i = 0; i < BUSHES.size(); i++) level.setBlock(new BlockPos(SCENE - 8 + i * 2, -60, -5), BUSHES.get(i), Block.UPDATE_CLIENTS);
            buildFarm(level, FARM_X, FARM_Z);
            buildPool(level, POOL_X, POOL_Z);
            // Fixed-colour leaves with snow on top, for the screenshot.
            Block[] leaves = {Blocks.CHERRY_LEAVES, Blocks.PALE_OAK_LEAVES, Blocks.AZALEA_LEAVES, Blocks.FLOWERING_AZALEA_LEAVES,
                    Blocks.YELLOW_POPLAR_LEAVES, Blocks.RED_POPLAR_LEAVES, Blocks.ORANGE_POPLAR_LEAVES, Blocks.OAK_LEAVES};
            for (int i = 0; i < leaves.length; i++) {
                BlockState leaf = leaves[i].defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true);
                for (int dy = 0; dy < 2; dy++) {
                    level.setBlock(new BlockPos(SCENE - 8 + i * 2, -60 + dy, -11), leaf, Block.UPDATE_CLIENTS);
                    level.setBlock(new BlockPos(SCENE - 8 + i * 2, -60 + dy, -12), leaf, Block.UPDATE_CLIENTS);
                }
                if (i % 2 == 0) continue; // every other pair stays bare to compare
                level.setBlock(new BlockPos(SCENE - 8 + i * 2, -58, -11), Blocks.SNOW.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(new BlockPos(SCENE - 8 + i * 2, -58, -12), Blocks.SNOW.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        });
        context.waitTicks(40);
        server.runCommand("tp @p " + (SCENE - 1) + " -58 -16 0 20");
        context.waitTicks(40);
        context.takeScreenshot("winter-1-leaves");
        server.runCommand("tp @p " + SCENE + " -59 -14 0 10");

        // --- Early in a storm: grass gets dusted before snow piles up ---
        cfg.snowfallChancePerChunkTick = 0.25f;
        server.runCommand("weather rain");
        context.waitTicks(200 / Fast.SPEED);
        int[] early = server.computeOnServer(s -> new int[]{dusted(s.overworld()), snowColumns(s.overworld())});
        System.out.printf("[SeasonsTest] early storm: %d dusted grass, %d snowy columns%n", early[0], early[1]);
        context.takeScreenshot("winter-2-dusting");
        check(early[0] > 20, "Grass wasn't dusted early in the storm: " + early[0]);

        // --- Heavy snow: tall flowers buried without drops, drifts under shelter ---
        cfg.snowfallChancePerChunkTick = 1f;
        context.waitTicks(1500 / Fast.SPEED);
        int drops = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(ItemEntity.class,
                new AABB(SCENE - 70, -64, -40, SCENE + 80, -30, 40)).size());
        int tallLeft = server.computeOnServer(s -> countTall(s.overworld()));
        int buried = server.computeOnServer(s -> buriedTall(s.overworld()));
        System.out.printf("[SeasonsTest] heavy snow: tall flowers standing %d, remembered %d, item drops %d%n", tallLeft, buried, drops);
        check(drops == 0, "Snow made items drop: " + drops);
        check(tallLeft < 8, "Snow didn't bury the tall flowers: " + tallLeft);
        check(buried >= 16 - tallLeft, "Buried tall flowers weren't remembered: " + buried);

        int[] bushes = server.computeOnServer(s -> bushState(s.overworld()));
        Farm farm = server.computeOnServer(s -> farmState(s.overworld(), FARM_X, FARM_Z));
        System.out.printf("[SeasonsTest] heavy snow: bushes standing %d, remembered %d; farm %s%n", bushes[0], bushes[1], farm);
        check(bushes[0] <= 1, "Snow didn't bury the bushes and saplings: " + bushes[0] + " standing");
        check(bushes[1] == BUSHES.size() - bushes[0], "Buried bushes weren't remembered: " + bushes[1]);
        check(farm.farmland <= 3, "Snow didn't cover the farmland: " + farm);
        check(farm.cropsRemembered >= 15 && farm.cropsStanding + farm.cropsRemembered == 18, "Buried crops weren't remembered: " + farm);
        check(farm.snowy >= 24, "Snow isn't lying on the field: " + farm);

        Drifts porch = server.computeOnServer(s -> porchSnow(s.overworld(), SCENE + 20, 0));
        int room = server.computeOnServer(s -> countBlocks(s.overworld(), Blocks.SNOW, SCENE + 41, SCENE + 45, -60, -58, -2, 2));
        int[] canopy = server.computeOnServer(s -> new int[]{
                countBlocks(s.overworld(), Blocks.SNOW, SCENE - 30, SCENE - 22, -60, -58, -4, 4),
                countBlocks(s.overworld(), Blocks.SNOW, SCENE - 30, SCENE - 22, -55, -55, -4, 4)});
        int maxNormal = server.computeOnServer(s -> maxLayers(s.overworld(), SCENE - 20, SCENE + 20, -20, 20));
        System.out.println("[SeasonsTest] deep open piles: " + server.computeOnServer(s -> deepPiles(s.overworld(), maxLayersNow(s.overworld()))));
        System.out.printf("[SeasonsTest] drifts: porch edge %d/%d, porch middle %d, closed room %d, under canopy %d, on canopy %d, open max layers %d%n",
                porch.edge, porch.edgeColumns, porch.middle, room, canopy[0], canopy[1], maxNormal);
        server.runCommand("tp @p " + (SCENE + 20) + " -59 -9 0 15");
        context.waitTicks(30);
        context.takeScreenshot("winter-3-porch-drift");
        check(porch.edge > porch.edgeColumns / 4, "Hardly any snow blew in under the porch edge: " + porch.edge);
        check(porch.middle == 0, "Snow reached the middle of the porch: " + porch.middle);
        check(room == 0, "Snow got into the closed room: " + room);
        check(canopy[0] > 0, "No snow blew in under the leaves");
        check(canopy[1] > 0, "No snow settled on top of the leaves");
        // The usual cap, plus the 2 extra layers wind drifts get in the lee of a block (the leaf row).
        int capNow = server.computeOnServer(s -> maxLayersNow(s.overworld())) + 2;
        check(maxNormal <= capNow, "Open ground away from any step has snow deeper than it should: " + maxNormal + " > " + capNow);

        // --- Blizzard: a thunderstorm in the cold piles snow higher ---
        server.runCommand("weather thunder");
        context.waitTicks(100);
        server.runCommand("tp @p " + SCENE + " -59 -14 0 -10");
        context.waitTicks(20);
        context.takeScreenshot("winter-4-blizzard");
        context.waitTicks(1400 / Fast.SPEED);
        int maxBlizzard = server.computeOnServer(s -> maxLayers(s.overworld(), SCENE - 20, SCENE + 20, -20, 20));
        System.out.printf("[SeasonsTest] blizzard: open max layers %d (was %d)%n", maxBlizzard, maxNormal);
        check(maxBlizzard > maxNormal, "The blizzard didn't pile snow higher: " + maxBlizzard + " vs " + maxNormal);
        server.runCommand("weather clear");
        context.waitTicks(200);

        // --- Shallow seagrass froze over like open water ---
        int[] pool = server.computeOnServer(s -> poolState(s.overworld(), POOL_X, POOL_Z));
        System.out.printf("[SeasonsTest] pond: ice %d (seagrass remembered under %d), seagrass %d%n", pool[0], pool[1], pool[2]);
        check(pool[0] > 0, "Seagrass kept the shallow pond from freezing");
        check(pool[1] == pool[0], "Seagrass frozen into the ice wasn't remembered: " + pool[1] + " of " + pool[0]);
        int tallIce = server.computeOnServer(s -> countBlocks(s.overworld(), Blocks.ICE, POOL_X, POOL_X + 4, GROUND, GROUND, POOL_Z + 2, POOL_Z + 2));
        System.out.printf("[SeasonsTest] pond: tall seagrass row frozen %d/5%n", tallIce);
        check(tallIce > 0, "Tall seagrass kept the deeper part of the pond from freezing");

        // --- Snow ramps: deeper snow at the foot of the step, so you can walk up without jumping ---
        Ramp ramp = server.computeOnServer(s -> rampState(s.overworld(), STEP_X, STEP_Z));
        System.out.printf("[SeasonsTest] ramp: %s, open max %d%n", ramp, maxBlizzard);
        System.out.println("[SeasonsTest] ramp profile along the walk (x: layers at ground+1 / ground+2): " + server.computeOnServer(s -> {
            StringBuilder sb = new StringBuilder();
            for (int x = STEP_X - 4; x <= STEP_X + 1; x++) {
                BlockState a1 = s.overworld().getBlockState(new BlockPos(x, -60, 0)), a2 = s.overworld().getBlockState(new BlockPos(x, -59, 0));
                sb.append(String.format(" %d:%s/%s", x - STEP_X,
                        a1.is(Blocks.SNOW) ? a1.getValue(SnowLayerBlock.LAYERS) : a1.getBlock().getDescriptionId().replace("block.minecraft.", ""),
                        a2.is(Blocks.SNOW) ? a2.getValue(SnowLayerBlock.LAYERS) : a2.getBlock().getDescriptionId().replace("block.minecraft.", "")));
            }
            ServerLevel lv = s.overworld();
            BlockPos foot = new BlockPos(STEP_X - 1, -60, 0);
            BlockPos top = lv.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, foot);
            BlockPos base = com.seasons.world.SeasonalWorldTicker.snowBase(lv, top);
            int stepSnow = com.seasons.world.SeasonalWorldTicker.stepSnow(lv, base == null ? top : base, SeasonsConfig.get());
            sb.append(String.format(" | foot top y=%d base=%s stepSnow=%d rampFor=%d depth=%d sky=%s",
                    top.getY(), base == null ? "none" : String.valueOf(base.getY()), stepSnow,
                    com.seasons.world.SeasonalWorldTicker.rampLayersFor(stepSnow),
                    base == null ? 0 : com.seasons.world.SeasonalWorldTicker.depth(lv, base), lv.canSeeSky(top)));
            return sb.toString();
        }));
        check(ramp.ramped >= ramp.columns / 2, "Snow didn't build up into a ramp at the step: " + ramp);
        context.runOnClient(c -> c.options.autoJump().set(false));
        server.runCommand("tp @p " + (STEP_X - 6) + ".5 -57 0.5 -90 15");
        context.waitTicks(40);
        double startY = context.computeOnClient(c -> c.player.getY());
        context.getInput().holdKey(o -> o.keyUp);
        context.waitTicks(50);
        context.getInput().releaseKey(o -> o.keyUp);
        double[] walked = context.computeOnClient(c -> new double[]{c.player.getX(), c.player.getY()});
        System.out.printf("[SeasonsTest] ramp walk: from y %.3f to x %.2f y %.3f (step top x %d, y -59)%n", startY, walked[0], walked[1], STEP_X);
        server.runCommand("tp @p " + (STEP_X - 6) + ".5 -58 6.5 -125 20");
        context.waitTicks(30);
        context.takeScreenshot("winter-4b-snow-ramp");
        check(walked[0] > STEP_X + 1 && walked[1] >= -59.01, "Couldn't walk up the snowy step without jumping: x " + walked[0] + " y " + walked[1]);

        // --- Catch-up: the far porch and brand-new chunks replay the storm and blizzard ---
        server.runCommand("tp @p " + FAR_PORCH + " -59 -9 0 15");
        context.waitTicks(200);
        Drifts far = server.computeOnServer(s -> porchSnow(s.overworld(), FAR_PORCH, 0));
        int freshMax = server.computeOnServer(s -> maxLayers(s.overworld(), FAR_PORCH - 40, FAR_PORCH - 10, -20, 20));
        System.out.printf("[SeasonsTest] caught up: porch edge %d/%d, middle %d; open max layers %d%n",
                far.edge, far.edgeColumns, far.middle, freshMax);
        context.takeScreenshot("winter-5-porch-caught-up");
        check(far.edge > far.edgeColumns / 4, "Catch-up gave the porch edge no drift: " + far.edge);
        check(far.middle == 0, "Catch-up put snow in the middle of the porch: " + far.middle);
        // Open ground with nothing to shelter it: deeper than the usual cap only because of the blizzard.
        int usualCap = server.computeOnServer(s -> maxLayersNow(s.overworld()));
        check(freshMax > usualCap, "Catch-up didn't replay the blizzard's depth: " + freshMax);
        Farm farFarm = server.computeOnServer(s -> farmState(s.overworld(), FAR_PORCH + 10, FARM_Z));
        int[] farPool = server.computeOnServer(s -> poolState(s.overworld(), FAR_PORCH + 10, -16));
        Ramp farRamp = server.computeOnServer(s -> rampState(s.overworld(), FAR_PORCH + 20, STEP_Z));
        System.out.printf("[SeasonsTest] caught up: farm %s; pond ice %d/%d; ramp %s%n", farFarm, farPool[0], farPool[1], farRamp);
        check(farFarm.farmland == 0 && farFarm.cropsRemembered == 18, "Catch-up didn't bury the farm: " + farFarm);
        check(farPool[0] == 25 && farPool[1] == 25, "Catch-up didn't freeze the seagrass pond: " + farPool[0]);
        int farTallBottoms = server.computeOnServer(s -> countBlocks(s.overworld(), Blocks.SEAGRASS,
                FAR_PORCH + 10, FAR_PORCH + 14, GROUND - 1, GROUND - 1, -14, -14));
        check(farTallBottoms == 5, "Tall seagrass frozen by catch-up should leave its bottom half: " + farTallBottoms);
        check(farRamp.ramped >= farRamp.columns / 2, "Catch-up didn't build a snow ramp: " + farRamp);

        // --- Spring: dusting thaws and the tall flowers come back ---
        server.runCommand("tp @p " + SCENE + " -59 -14 0 10");
        cfg.snowfallChancePerChunkTick = 0f;
        cfg.meltChancePerChunkTick = 1f;
        server.runCommand("season set spring");
        server.runCommand("season skip 6");
        context.waitTicks(1600 / Fast.SPEED);
        cfg.vegetationChancePerChunkTick = 1f;
        context.waitTicks(1200 / Fast.SPEED);
        // Melting speed follows the temperature, so give the last deep drifts a little longer.
        for (int extra = 0; extra < 10; extra++) {
            boolean done = server.computeOnServer(s -> dusted(s.overworld()) == 0
                    && bushState(s.overworld())[0] == BUSHES.size()
                    && farmState(s.overworld(), FARM_X, FARM_Z).cropsRemembered == 0);
            if (done) break;
            System.out.println("[SeasonsTest] spring: still thawing, waiting longer");
            context.waitTicks(200 / Fast.SPEED);
        }
        int dustLeft = server.computeOnServer(s -> dusted(s.overworld()));
        int tallBack = server.computeOnServer(s -> countTall(s.overworld()));
        int[] bushesBack = server.computeOnServer(s -> bushState(s.overworld()));
        Farm farmBack = server.computeOnServer(s -> farmState(s.overworld(), FARM_X, FARM_Z));
        int[] poolBack = server.computeOnServer(s -> poolState(s.overworld(), POOL_X, POOL_Z));
        System.out.printf("[SeasonsTest] spring: bushes back %d/%d; farm %s; pond ice %d, seagrass %d/25, tall %d/5%n",
                bushesBack[0], BUSHES.size(), farmBack, poolBack[0], poolBack[2], poolBack[3]);
        int snowLeft = server.computeOnServer(s -> countBlocks(s.overworld(), Blocks.SNOW, SCENE - 30, SCENE + 30, -62, -50, -20, 20));
        System.out.printf("[SeasonsTest] spring: dusted %d, snow %d, tall flowers back %d/16%n", dustLeft, snowLeft, tallBack);
        context.takeScreenshot("winter-6-spring");
        if (dustLeft > 0) System.out.println("[SeasonsTest] still dusted: " + server.computeOnServer(s -> dustedSpots(s.overworld())));
        check(dustLeft == 0, "Dusting didn't thaw: " + dustLeft);
        check(tallBack == 16, "Not all tall flowers grew back: " + tallBack);
        check(bushesBack[0] == BUSHES.size(), "Not all bushes and saplings grew back: " + bushesBack[0]);
        check(farmBack.farmland == 27, "The farmland didn't come back: " + farmBack);
        check(farmBack.cropsStanding == 18 && farmBack.ripeWheat == 9, "The crops didn't come back as they were: " + farmBack);
        check(poolBack[0] == 0 && poolBack[2] == 25, "The seagrass didn't come back after the thaw: " + poolBack[2]);
        check(poolBack[3] == 5, "The tall seagrass didn't come back whole: " + poolBack[3] + " of 5");
    }

    // ------------------------------------------------------------------ scene extras

    /** 9x3 farmland: ripe wheat, half-grown carrots, an empty row, and water alongside. */
    private static void buildFarm(ServerLevel level, int x0, int z0) {
        BlockState farmland = Blocks.FARMLAND.defaultBlockState().setValue(BlockStateProperties.MOISTURE, 7);
        for (int dx = 0; dx < 9; dx++) {
            for (int dz = 0; dz < 3; dz++) level.setBlock(new BlockPos(x0 + dx, GROUND, z0 + dz), farmland, Block.UPDATE_CLIENTS);
            level.setBlock(new BlockPos(x0 + dx, -60, z0), Blocks.WHEAT.defaultBlockState().setValue(BlockStateProperties.AGE_7, 7), Block.UPDATE_CLIENTS);
            level.setBlock(new BlockPos(x0 + dx, -60, z0 + 1), Blocks.CARROTS.defaultBlockState().setValue(BlockStateProperties.AGE_7, 3), Block.UPDATE_CLIENTS);
            level.setBlock(new BlockPos(x0 + dx, GROUND, z0 + 3), Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    /** A 5x5 pond one block deep, full of seagrass. */
    /** A 5x5 pond full of seagrass: one block deep, except the middle row, two deep with tall seagrass. */
    private static void buildPool(ServerLevel level, int x0, int z0) {
        BlockState tallBottom = Blocks.TALL_SEAGRASS.defaultBlockState();
        BlockState tallTop = tallBottom.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
        for (int dx = 0; dx < 5; dx++) {
            for (int dz = 0; dz < 5; dz++) {
                BlockPos p = new BlockPos(x0 + dx, GROUND, z0 + dz);
                if (dz == 2) {
                    level.setBlock(p.below(), tallBottom, Block.UPDATE_CLIENTS);
                    level.setBlock(p, tallTop, Block.UPDATE_CLIENTS);
                } else {
                    level.setBlock(p, Blocks.SEAGRASS.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    /** A 9x9 stone platform one block high. */
    private static void buildStep(TestServerContext server, int x0, int z0) {
        server.runCommand("fill " + x0 + " -60 " + z0 + " " + (x0 + 8) + " -60 " + (z0 + 8) + " minecraft:stone");
    }

    private record Farm(int farmland, int cropsStanding, int cropsRemembered, int ripeWheat, int snowy) {}

    private static Farm farmState(ServerLevel level, int x0, int z0) {
        int farmland = 0, standing = 0, remembered = 0, ripe = 0, snowy = 0;
        for (int dx = 0; dx < 9; dx++) {
            for (int dz = 0; dz < 3; dz++) {
                BlockPos ground = new BlockPos(x0 + dx, GROUND, z0 + dz), crop = ground.above();
                if (level.getBlockState(ground).is(Blocks.FARMLAND)) farmland++;
                if (level.getBlockState(crop).is(Blocks.SNOW)) snowy++;
                if (dz == 2) continue;
                BlockState state = level.getBlockState(crop);
                if (state.is(Blocks.WHEAT) || state.is(Blocks.CARROTS)) standing++;
                if (state.is(Blocks.WHEAT) && state.getValue(BlockStateProperties.AGE_7) == 7) ripe++;
                if (BuriedPlants.get(level.getChunkAt(crop)).get(crop.asLong()) != null) remembered++;
            }
        }
        return new Farm(farmland, standing, remembered, ripe, snowy);
    }

    /** {bushes standing, bushes remembered under snow}. */
    private static int[] bushState(ServerLevel level) {
        int standing = 0, remembered = 0;
        for (int i = 0; i < BUSHES.size(); i++) {
            BlockPos p = new BlockPos(SCENE - 8 + i * 2, -60, -5);
            if (level.getBlockState(p).is(BUSHES.get(i).getBlock())) standing++;
            BlockState kept = BuriedPlants.get(level.getChunkAt(p)).get(p.asLong());
            if (kept != null && kept.is(BUSHES.get(i).getBlock())) remembered++;
        }
        return new int[]{standing, remembered};
    }

    /** {ice, ice with seagrass remembered under it, seagrass}. */
    /** Ice, ice with seagrass remembered under it, seagrass at the surface, and whole tall seagrass (of 5). */
    private static int[] poolState(ServerLevel level, int x0, int z0) {
        int ice = 0, remembered = 0, grass = 0, tall = 0;
        for (int dx = 0; dx < 5; dx++) {
            for (int dz = 0; dz < 5; dz++) {
                BlockPos p = new BlockPos(x0 + dx, GROUND, z0 + dz);
                BlockState s = level.getBlockState(p);
                boolean tallTop = s.is(Blocks.TALL_SEAGRASS) && s.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER;
                if (s.is(Blocks.SEAGRASS) || tallTop) grass++;
                if (tallTop && level.getBlockState(p.below()).is(Blocks.TALL_SEAGRASS)) tall++;
                if (s.is(Blocks.ICE)) {
                    ice++;
                    BlockState kept = BuriedPlants.get(level.getChunkAt(p)).get(p.asLong());
                    if (kept != null && (kept.is(Blocks.SEAGRASS) || kept.is(Blocks.TALL_SEAGRASS))) remembered++;
                }
            }
        }
        return new int[]{ice, remembered, grass, tall};
    }

    private record Ramp(int columns, int ramped, int maxAtFoot, int maxOnTop) {}

    /** Snow at the foot of the platform (the ring of columns around it) and on top of it. */
    private static Ramp rampState(ServerLevel level, int x0, int z0) {
        int columns = 0, ramped = 0, maxFoot = 0, maxTop = 0;
        for (int dx = -1; dx <= 9; dx++) {
            for (int dz = -1; dz <= 9; dz++) {
                boolean foot = dx == -1 || dx == 9 || dz == -1 || dz == 9;
                boolean corner = (dx == -1 || dx == 9) && (dz == -1 || dz == 9);
                if (corner) continue;
                BlockState s = level.getBlockState(new BlockPos(x0 + dx, foot ? -60 : -59, z0 + dz));
                int layers = s.is(Blocks.SNOW) ? s.getValue(SnowLayerBlock.LAYERS) : 0;
                if (foot) {
                    columns++;
                    if (layers >= 5) ramped++;
                    maxFoot = Math.max(maxFoot, layers);
                } else {
                    maxTop = Math.max(maxTop, layers);
                }
            }
        }
        return new Ramp(columns, ramped, maxFoot, maxTop);
    }

    private static void buildPorch(TestServerContext server, int cx, int cz) {
        // An 11x11 stone roof 3 blocks up, open on all sides: its middle is 5+ blocks from open sky.
        server.runCommand("fill " + (cx - 5) + " -57 " + (cz - 5) + " " + (cx + 5) + " -57 " + (cz + 5) + " minecraft:stone");
    }

    private record Drifts(int edge, int edgeColumns, int middle) {}

    /** Snow under the porch: in the outer ring (1 block in) and the middle 3x3 (5+ blocks in). */
    private static Drifts porchSnow(ServerLevel level, int cx, int cz) {
        int edge = 0, edgeColumns = 0, middle = 0;
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                boolean snow = level.getBlockState(new BlockPos(cx + dx, -60, cz + dz)).is(Blocks.SNOW);
                if (Math.max(Math.abs(dx), Math.abs(dz)) == 5) {
                    edgeColumns++;
                    if (snow) edge++;
                } else if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1 && snow) {
                    middle++;
                }
            }
        }
        return new Drifts(edge, edgeColumns, middle);
    }

    /** Open grass around the scene showing the snowy look with no snow on top. */
    private static int dusted(ServerLevel level) {
        int n = 0;
        for (BlockPos p : BlockPos.betweenClosed(SCENE - 20, GROUND, -20, SCENE + 20, GROUND, 20)) {
            BlockState s = level.getBlockState(p);
            if (s.is(Blocks.GRASS_BLOCK) && s.getValue(BlockStateProperties.SNOWY) && !level.getBlockState(p.above()).is(Blocks.SNOW)) n++;
        }
        return n;
    }

    private static String dustedSpots(ServerLevel level) {
        StringBuilder sb = new StringBuilder();
        for (BlockPos p : BlockPos.betweenClosed(SCENE - 20, GROUND, -20, SCENE + 20, GROUND, 20)) {
            BlockState s = level.getBlockState(p);
            if (s.is(Blocks.GRASS_BLOCK) && s.getValue(BlockStateProperties.SNOWY) && !level.getBlockState(p.above()).is(Blocks.SNOW)) {
                sb.append(String.format(" (%d,%d) above=%s sky=%s;", p.getX() - SCENE, p.getZ(),
                        level.getBlockState(p.above()).getBlock().getDescriptionId().replace("block.minecraft.", ""), level.canSeeSky(p.above())));
            }
        }
        return sb.toString();
    }

    private static int snowColumns(ServerLevel level) {
        return countBlocks(level, Blocks.SNOW, SCENE - 20, SCENE + 20, -60, -60, -20, 20);
    }

    private static int countTall(ServerLevel level) {
        int n = 0;
        for (int i = 0; i < 16; i++) {
            BlockState s = level.getBlockState(new BlockPos(SCENE - 8 + i, -60, -8));
            if (TALL_FLOWERS.contains(s.getBlock()) && level.getBlockState(new BlockPos(SCENE - 8 + i, -59, -8)).is(s.getBlock())) n++;
        }
        return n;
    }

    private static int buriedTall(ServerLevel level) {
        int n = 0;
        for (int i = 0; i < 16; i++) {
            BlockPos p = new BlockPos(SCENE - 8 + i, -60, -8);
            LevelChunk chunk = level.getChunkAt(p);
            BlockState plant = BuriedPlants.get(chunk).get(p.asLong());
            if (plant != null && TALL_FLOWERS.contains(plant.getBlock())) n++;
        }
        return n;
    }

    /** The open-ground snow cap at the scene right now. */
    private static int maxLayersNow(ServerLevel level) {
        return com.seasons.world.SeasonalWorldTicker.maxLayers(SeasonsConfig.get(), false);
    }

    /** Where snow is deeper than {@code over} layers near the scene, and what's beside it (debugging aid). */
    private static String deepPiles(ServerLevel level, int over) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (BlockPos p : BlockPos.betweenClosed(SCENE - 20, -60, -20, SCENE + 20, -60, 20)) {
            BlockState s = level.getBlockState(p);
            if (!s.is(Blocks.SNOW) || s.getValue(SnowLayerBlock.LAYERS) <= over) continue;
            if (n++ >= 6) continue;
            sb.append(String.format("%n  (%d,%d) %d layers, sides:", p.getX() - SCENE, p.getZ(), s.getValue(SnowLayerBlock.LAYERS)));
            for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                sb.append(" ").append(level.getBlockState(p.relative(d)).getBlock().getDescriptionId().replace("block.minecraft.", ""));
            }
        }
        return n + " piles" + sb;
    }

    private static int maxLayers(ServerLevel level, int x0, int x1, int z0, int z1) {
        int max = 0;
        for (BlockPos p : BlockPos.betweenClosed(x0, -60, z0, x1, -60, z1)) {
            BlockState s = level.getBlockState(p);
            if (s.is(Blocks.SNOW)) max = Math.max(max, s.getValue(SnowLayerBlock.LAYERS));
        }
        return max;
    }

    private static int countBlocks(ServerLevel level, Block block, int x0, int x1, int y0, int y1, int z0, int z1) {
        int n = 0;
        for (BlockPos p : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) if (level.getBlockState(p).is(block)) n++;
        return n;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
