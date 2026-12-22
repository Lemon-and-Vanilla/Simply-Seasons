package com.seasons.world;

import com.seasons.config.SeasonsConfig;
import com.seasons.season.Season;
import com.seasons.season.SeasonCalendar;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SegmentableBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Map;
import java.util.function.Predicate;

/**
 * Seasonal ground cover, one column per roll:
 * <ul>
 *   <li><b>Spring:</b> once the snow has melted and it's warm enough, wildflowers slowly bloom on
 *       open grass, thinning out where enough are already nearby.</li>
 *   <li><b>Spring/summer:</b> short grass that the snow buried grows back.</li>
 *   <li><b>Autumn:</b> leaf litter drifts down under deciduous trees and up to a few blocks out
 *       from them, building up one segment at a time.</li>
 *   <li><b>Spring/summer:</b> old leaf litter slowly rots away.</li>
 * </ul>
 * In winter, falling snow buries both (see {@link SeasonalWorldTicker}).
 */
public final class SeasonalVegetation {
    private static final int CANOPY_SCAN = 16;

    private SeasonalVegetation() {}

    static void tick(ServerLevel level, LevelChunk chunk, RandomSource random, SeasonsConfig cfg) {
        // Plants the snow buried grow back where they were, one at a time, once it's warm.
        if (cfg.enableSpringFlowers) restoreBuried(level, chunk, random, cfg);

        ChunkPos cp = chunk.getPos();
        int x = cp.getMinBlockX() + random.nextInt(16);
        int z = cp.getMinBlockZ() + random.nextInt(16);
        // Ground under any tree canopy: the first spot above solid, non-leaf blocks.
        BlockPos ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z));
        if (!DryBiomes.naturallyWet(level.getBiome(ground).value())) return;

        Season season = SeasonCalendar.season();
        BlockState here = level.getBlockState(ground);

        if (season == Season.AUTUMN) {
            if (cfg.enableFallingLeaves) dropLeaves(level, ground, here, random, cfg);
        } else if (season == Season.SPRING || season == Season.SUMMER) {
            if (cfg.enableFallingLeaves && here.is(Blocks.LEAF_LITTER) && random.nextInt(3) == 0) {
                rotLitter(level, ground, here);
            } else if (cfg.enableSpringFlowers && cfg.randomSpringGrowth) {
                regrow(level, ground, here, random, cfg, season == Season.SPRING);
            }
        }
    }

    /** What grew in naturally snowy land comes back at this many degrees Celsius: its summers peak at 7. */
    private static final float COLD_LAND = 5f;

    /** Whether plants buried by snow at {@code pos} grow back now. */
    static boolean warmEnough(ServerLevel level, BlockPos pos, SeasonsConfig cfg) {
        float needs = cfg.flowerBloomCelsius;
        if (level.getBiome(pos).value().getBaseTemperature() < Temperature.FREEZING) needs = Math.min(needs, COLD_LAND);
        return Temperature.celsiusAt(level, pos) >= needs;
    }

    private static void restoreBuried(ServerLevel level, LevelChunk chunk, RandomSource random, SeasonsConfig cfg) {
        Map.Entry<Long, BlockState> entry = BuriedPlants.random(chunk, random);
        if (entry == null) return;
        BlockPos pos = BlockPos.of(entry.getKey());
        if (!warmEnough(level, pos, cfg)) return;
        if (BuriedPlants.tryRestore(level, pos, entry.getValue())) {
            BuriedPlants.edit(chunk, m -> m.remove(entry.getKey()));
        }
    }

    // --- Autumn leaf fall ---

    /** Tries per roll at finding a tree within the leaf-fall radius. */
    private static final int LEAF_SOURCE_TRIES = 4;

    /**
     * Leaf litter builds up under deciduous trees and, more thinly, up to
     * {@link SeasonsConfig#leafFallRadius} blocks out from them: thick under the canopy, a light
     * scattering at the edge of the radius.
     */
    private static void dropLeaves(ServerLevel level, BlockPos ground, BlockState here, RandomSource random, SeasonsConfig cfg) {
        int radius = cfg.leafFallRadius;
        int distance = distanceToCanopy(level, ground, random, radius);
        if (distance < 0) return;
        // Fewer leaves reach further out, and they don't pile up as deep.
        if (distance > 0 && random.nextFloat() > 1f - 0.6f * distance / radius) return;
        int maxAmount = distance == 0 ? SegmentableBlock.MAX_SEGMENT
                : Math.max(1, SegmentableBlock.MAX_SEGMENT - 1 - (distance - 1) * 3 / radius);

        if (here.is(Blocks.LEAF_LITTER)) {
            int amount = here.getValue(SegmentableBlock.AMOUNT);
            if (amount < maxAmount) {
                level.setBlockAndUpdate(ground, here.setValue(SegmentableBlock.AMOUNT, amount + 1));
            }
            return;
        }
        if (!here.isAir() && !here.is(Blocks.SHORT_GRASS)) return;

        BlockState litter = withRandomFacing(Blocks.LEAF_LITTER.defaultBlockState(), random)
                .setValue(SegmentableBlock.AMOUNT, 1);
        if (litter.canSurvive(level, ground)) level.setBlockAndUpdate(ground, litter);
    }

    /**
     * Blocks from {@code ground} to a deciduous canopy: 0 if it's right overhead, otherwise the
     * nearest of a few random columns within {@code radius} that has one, or -1 if none was found.
     */
    private static int distanceToCanopy(ServerLevel level, BlockPos ground, RandomSource random, int radius) {
        if (hasDeciduousCanopy(level, ground.getX(), ground.getY(), ground.getZ())) return 0;
        int best = -1;
        for (int i = 0; i < LEAF_SOURCE_TRIES && radius > 0; i++) {
            int dx = random.nextInt(2 * radius + 1) - radius;
            int dz = random.nextInt(2 * radius + 1) - radius;
            int d = (int) Math.ceil(Math.sqrt(dx * dx + dz * dz));
            if (d == 0 || d > radius || (best > 0 && d >= best)) continue;
            if (hasDeciduousCanopy(level, ground.getX() + dx, ground.getY(), ground.getZ() + dz)) best = d;
        }
        return best;
    }

    /**
     * True if there are leaves from a tree that drops its leaves (not spruce/pine) in column x,z,
     * within {@link #CANOPY_SCAN} blocks above height y. Unloaded columns count as none.
     */
    private static boolean hasDeciduousCanopy(ServerLevel level, int x, int y, int z) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, y, z);
        if (!level.hasChunkAt(m)) return false;
        for (int i = 1; i <= CANOPY_SCAN; i++) {
            m.setY(y + i);
            BlockState state = level.getBlockState(m);
            if (state.getBlock() instanceof LeavesBlock) {
                return !state.is(Blocks.SPRUCE_LEAVES);
            }
        }
        return false;
    }

    private static void rotLitter(ServerLevel level, BlockPos pos, BlockState litter) {
        int amount = litter.getValue(SegmentableBlock.AMOUNT);
        if (amount > 1) {
            level.setBlockAndUpdate(pos, litter.setValue(SegmentableBlock.AMOUNT, amount - 1));
        } else {
            level.removeBlock(pos, false);
        }
    }

    // --- Spring flowers and regrowing grass ---

    /**
     * Open grass that has thawed out sprouts new growth: mostly short grass (replacing what the
     * snow buried), and in spring the occasional flower.
     */
    private static void regrow(ServerLevel level, BlockPos ground, BlockState here, RandomSource random,
                               SeasonsConfig cfg, boolean spring) {
        if (!here.isAir()) return;
        if (!level.getBlockState(ground.below()).is(Blocks.GRASS_BLOCK)) return;
        if (!level.canSeeSky(ground)) return; // open meadows, not under trees
        if (Temperature.celsiusAt(level, ground) < cfg.flowerBloomCelsius) return;
        // Wait until the last of the snow around here has melted.
        if (nearbyCount(level, ground, s -> s.is(Blocks.SNOW)) > 0) return;

        if (spring && random.nextFloat() < 0.3f
                && nearbyCount(level, ground, s -> s.is(BlockTags.SMALL_FLOWERS) || s.is(Blocks.WILDFLOWERS)) < cfg.maxFlowersNearby) {
            BlockState flower = pickFlower(Temperature.at(level, ground), random);
            if (flower.canSurvive(level, ground)) level.setBlockAndUpdate(ground, flower);
            return;
        }

        if (nearbyCount(level, ground, s -> s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS)) < cfg.maxGrassNearby) {
            BlockState grass = Blocks.SHORT_GRASS.defaultBlockState();
            if (grass.canSurvive(level, ground)) level.setBlockAndUpdate(ground, grass);
        }
    }

    /** Counts matching blocks within 3 blocks horizontally and 2 vertically. */
    private static int nearbyCount(ServerLevel level, BlockPos center, Predicate<BlockState> match) {
        int count = 0;
        for (BlockPos p : BlockPos.betweenClosed(center.offset(-3, -2, -3), center.offset(3, 2, 3))) {
            if (match.test(level.getBlockState(p))) count++;
        }
        return count;
    }

    /** Cooler places get hardier blues and whites; warmer ones get more reds and yellows. */
    private static BlockState pickFlower(float temperature, RandomSource random) {
        Block[] cool = {Blocks.DANDELION, Blocks.AZURE_BLUET, Blocks.OXEYE_DAISY, Blocks.CORNFLOWER, Blocks.WILDFLOWERS};
        Block[] warm = {Blocks.DANDELION, Blocks.POPPY, Blocks.POPPY, Blocks.OXEYE_DAISY, Blocks.CORNFLOWER,
                Blocks.ALLIUM, Blocks.WILDFLOWERS};
        Block[] palette = temperature < 0.5f ? cool : warm;
        Block block = palette[random.nextInt(palette.length)];
        BlockState state = withRandomFacing(block.defaultBlockState(), random);
        if (state.hasProperty(SegmentableBlock.AMOUNT)) {
            state = state.setValue(SegmentableBlock.AMOUNT, 1 + random.nextInt(SegmentableBlock.MAX_SEGMENT));
        }
        return state;
    }

    private static BlockState withRandomFacing(BlockState state, RandomSource random) {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.Plane.HORIZONTAL.getRandomDirection(random));
        }
        return state;
    }
}
