package com.seasons.world;

import com.seasons.config.SeasonsConfig;
import com.seasons.season.SeasonCalendar;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.IceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.TallSeagrassBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Map;
import java.util.Set;

/**
 * Gradual world changes, applied a column at a time per chunk tick (the same way vanilla
 * freezes water). Vanilla already handles snowfall and freezing because it reads our seasonal
 * temperature; this adds the rest of the cycle:
 * <ul>
 *   <li>Snow layers shrink and vanish, and surface ice thaws, once it's above freezing. The warmer
 *       it is, the faster the thaw; the midday sun and warm rain speed it up, and bare dirt can
 *       turn to mud for a while.</li>
 *   <li>While it snows, snow piles up past vanilla's single layer (every storm adds to it) and
 *       buries flowers, grass, ferns, bushes, saplings and fallen leaves, and open farmland with
 *       its crops. Buried plants are remembered ({@link BuriedPlants}) and grow back in the same
 *       spot after the thaw.</li>
 *   <li>Snow piles up deeper at the foot of 1-block steps and in 1-block dips, so the snow makes
 *       a ramp you can walk up.</li>
 *   <li>Shallow water with seagrass in it freezes like open water.</li>
 *   <li>Before the first layer settles, grass gets a light dusting: random blocks switch to their
 *       snowy look.</li>
 *   <li>Wind blows some snow a few blocks in under trees and overhangs ({@link SnowDrifts}), piles it
 *       up behind walls and ridges and strips it off hilltops ({@link Wind}).</li>
 *   <li>Snow falls through bare deciduous trees in winter ({@link Canopy}).</li>
 *   <li>A thunderstorm in the cold is a blizzard: snow falls faster and piles higher.</li>
 *   <li>Spring regrowth and autumn leaf litter, via {@link SeasonalVegetation}.</li>
 * </ul>
 * {@link SnowCatchUp} applies the same rules in bulk to chunks that load in.
 */
public final class SeasonalWorldTicker {
    /** Small plants that falling snow covers up (replaces with a snow layer). */
    private static final Set<Block> SNOW_BURIES = Set.of(
            Blocks.SHORT_GRASS, Blocks.TALL_GRASS, Blocks.FERN, Blocks.LARGE_FERN,
            Blocks.BUSH, Blocks.SHORT_DRY_GRASS, Blocks.TALL_DRY_GRASS, Blocks.DEAD_BUSH, Blocks.FIREFLY_BUSH,
            Blocks.LEAF_LITTER, Blocks.PINK_PETALS, Blocks.WILDFLOWERS,
            Blocks.SUNFLOWER, Blocks.LILAC, Blocks.ROSE_BUSH, Blocks.PEONY);

    /** One layer of snow. */
    static final BlockState SNOW_LAYER = Blocks.SNOW.defaultBlockState();

    private SeasonalWorldTicker() {}

    /** Extra speed-up the gametests use to fast forward through storms and thaws. */
    public static volatile int speedForTests = 1;
    /** {@code /season tickrate}: how many times per tick the seasonal changes run. */
    private static volatile int tickRate = 1;

    public static void setTickRate(int rate) {
        tickRate = Math.max(1, rate);
    }

    public static int tickRate() {
        return tickRate;
    }

    /**
     * How many times per tick the seasonal changes run (snowfall, melting, freezing, plants).
     * {@link SnowCatchUp} speeds up its replay to match, so caught-up chunks agree with live ones.
     */
    public static int speed() {
        return tickRate * speedForTests;
    }

    /**
     * The block at {@code pos}, read straight from {@code chunk} if it's in there (nearly always:
     * the chunk is the one being worked on) and through the level if not. The answer is the same;
     * going through the level looks the chunk up again for every block.
     */
    static BlockState read(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        return holds(chunk, pos.getX(), pos.getZ()) ? chunk.getBlockState(pos) : level.getBlockState(pos);
    }

    /** The loaded chunk at block x,z, or null: {@code chunk} itself if that's the one. */
    static LevelChunk chunkNow(ServerLevel level, LevelChunk chunk, int x, int z) {
        return holds(chunk, x, z) ? chunk : level.getChunkSource().getChunkNow(x >> 4, z >> 4);
    }

    private static boolean holds(LevelChunk chunk, int x, int z) {
        return chunk != null && chunk.getPos().x() == x >> 4 && chunk.getPos().z() == z >> 4;
    }

    public static void tickChunk(ServerLevel level, LevelChunk chunk) {
        if (!SeasonCalendar.isActive() || !Temperature.hasSeasons(level)) return;
        for (int i = speed(); i > 0; i--) tickChunkOnce(level, chunk);
    }

    private static void tickChunkOnce(ServerLevel level, LevelChunk chunk) {
        SeasonsConfig cfg = SeasonsConfig.get();
        RandomSource random = level.getRandom();

        if (cfg.enableMelting && random.nextFloat() < cfg.meltChancePerChunkTick) {
            meltColumn(level, chunk, randomTop(chunk, random), random, cfg);
        }

        // Water freezing (vanilla's own check is switched off in ServerLevelMixin): tried at the
        // fastest pace, then each try keeps the share its temperature allows.
        if (random.nextFloat() < FREEZE_SPEED_MAX / 16f) {
            freezeStep(level, chunk, randomTop(chunk, random), random, cfg);
        }

        if (level.isRaining()) {
            boolean blizzard = isBlizzard(level, cfg);
            float rate = blizzard ? cfg.blizzardSnowfallMultiplier : 1f;
            // Rolled at the fastest pace; each try keeps the share its temperature allows.
            for (float budget = cfg.snowfallChancePerChunkTick * rate * SNOW_SPEED_MAX; budget > 0f; budget -= 1f) {
                if (random.nextFloat() < budget) snowfallStep(level, chunk, randomTop(chunk, random), blizzard, random, cfg, false);
            }
            if (cfg.enableSnowDusting && random.nextFloat() < cfg.snowDustingChancePerChunkTick * rate) {
                snowfallStep(level, chunk, randomTop(chunk, random), blizzard, random, cfg, true);
            }
        }

        if (random.nextFloat() < cfg.vegetationChancePerChunkTick) {
            SeasonalVegetation.tick(level, chunk, random, cfg);
        }
    }

    /**
     * The weather over one column, worked out once and shared by everything that melts in it:
     * how far above freezing the air is, the sky, and whether rain (not snow) is falling.
     */
    private record Weather(float warmth, Sky sky, boolean rain) {}

    /** One melt try on a column: its surface snow and ice, and any snow under trees and overhangs. */
    private static void meltColumn(ServerLevel level, LevelChunk chunk, BlockPos top, RandomSource random, SeasonsConfig cfg) {
        Biome biome = level.getBiome(top).value();
        if (!biome.hasPrecipitation()) return;
        float temperature = Temperature.at(level, biome, top);
        float warmth = temperature - Temperature.FREEZING;
        Sky sky = Sky.now(level);
        // Too cold for anything here to melt, even in full sun against a warm wall: nothing to look for.
        if (Sun.warmestFelt(warmth, sky) <= MELT_THRESHOLD) return;
        Weather weather = new Weather(warmth, sky, sky.raining() && !Temperature.snowsAt(temperature, top));

        BlockPos snowPos = findSnow(level, chunk, top);
        if (snowPos != null) {
            meltStep(level, chunk, snowPos, weather, random, cfg);
        } else {
            thawIceSometimes(level, chunk, top, warmth, random);
            thawDust(level, chunk, top, weather, random);
        }
        // Snow under trees and overhangs (blown in, or fallen through bare branches) melts too.
        SnowDrifts.Drift drift = SnowDrifts.find(level, chunk, top, cfg);
        BlockPos driftPos = drift != null ? drift.pos() : null;
        if (driftPos != null) meltAt(level, chunk, driftPos, weather, random, cfg);
        BlockPos ground = groundUnderLeaves(chunk, top);
        if (ground.getY() < top.getY()) {
            if (!samePile(level, chunk, ground, driftPos)) meltAt(level, chunk, ground, weather, random, cfg);
            // Ice under the leaves thaws too, once the snow on it is gone.
            if (findSnow(level, chunk, ground) == null) thawIceSometimes(level, chunk, ground, warmth, random);
        }
    }

    /** Ice thaws once it's above freezing, sooner the warmer it is. */
    private static void thawIceSometimes(ServerLevel level, LevelChunk chunk, BlockPos top, float warmth, RandomSource random) {
        if (warmth > MELT_THRESHOLD && random.nextFloat() < Math.min(1f, warmth * 4f)) thawIce(level, chunk, top, true);
    }

    // ---------------------------------------------------------------- speed vs. temperature

    public static final float SNOW_SPEED_MAX = 1.5f;
    public static final float FREEZE_SPEED_MAX = 3f;

    /**
     * How fast snow piles up at this warmth (biome temperature units above freezing), relative
     * to {@code snowfallChancePerChunkTick}. Like real snowfall, the heaviest snow comes from
     * -3°C to -10°C (27°F to 14°F): 1.5x. Wet snow right at freezing builds up at half speed, and
     * in deep cold the air holds little moisture, so it tapers off to light, fine snow (0.4x at
     * -25°C / -13°F and colder).
     */
    public static float snowSpeed(float warmth) {
        float below = -warmth * 25f;
        if (below <= 3f) return 0.5f + Math.max(0f, below) / 3f;
        if (below <= 10f) return SNOW_SPEED_MAX;
        return Math.max(0.4f, SNOW_SPEED_MAX - (below - 10f) * (1.1f / 15f));
    }

    /**
     * How fast water freezes at this warmth, relative to vanilla: a quarter as fast just below
     * freezing, vanilla's pace at -4°C (25°F), three times as fast at -12°C (10°F) or colder.
     */
    public static float freezeSpeed(float warmth) {
        float below = -warmth * 25f;
        return Math.max(0.25f, Math.min(FREEZE_SPEED_MAX, below / 4f));
    }

    /**
     * Tries to freeze the water at the top of a column, with vanilla's rules (cold, dim, ice
     * growing in from the edges), at a pace set by how cold it is. Water under tree leaves
     * counts too. Shallow water with seagrass in it freezes too (vanilla leaves it open).
     */
    private static void freezeStep(ServerLevel level, LevelChunk chunk, BlockPos top, RandomSource random, SeasonsConfig cfg) {
        // Look past any leaves overhead to the water under them.
        BlockPos water = groundUnderLeaves(chunk, top).below();
        if (!chunk.getFluidState(water).isSource()) return;
        Biome biome = level.getBiome(water).value();
        float warmth = Temperature.at(level, biome, water) - Temperature.FREEZING;
        if (warmth >= 0f || random.nextFloat() * FREEZE_SPEED_MAX >= freezeSpeed(warmth)) return;
        if (biome.shouldFreeze(level, water)) {
            freezeWater(level, chunk, water);
        } else if (cfg.iceCoversShallowSeagrass) {
            freezeSeagrass(level, chunk, water);
        }
    }

    /** A thunderstorm where it's cold enough to snow is a blizzard. */
    public static boolean isBlizzard(ServerLevel level, SeasonsConfig cfg) {
        return cfg.enableBlizzards && level.isThundering();
    }

    /**
     * One flake of snowfall on a column: onto the open surface, and (less often) onto sheltered
     * ground nearby that the wind can reach. With {@code dustOnly} it just dusts bare grass.
     */
    private static void snowfallStep(ServerLevel level, LevelChunk chunk, BlockPos top, boolean blizzard,
                                     RandomSource random, SeasonsConfig cfg, boolean dustOnly) {
        Biome biome = level.getBiome(top).value();
        if (!biome.hasPrecipitation()) return;
        // Rain or snow here: the same answer as Biome.getPrecipitationAt, from one temperature lookup.
        float temperature = Temperature.at(level, biome, top);
        if (!Temperature.snowsAt(temperature, top)) return;
        float warmth = temperature - Temperature.FREEZING;
        if (!dustOnly && random.nextFloat() * SNOW_SPEED_MAX >= snowSpeed(warmth)) return;
        int cap = maxLayers(cfg, blizzard);
        if (openToSky(level, chunk, top)) {
            if (dustOnly) {
                dust(level, chunk, top);
            } else {
                // At the foot of a step the snow drifts deeper (and twice as fast) into a ramp.
                BlockPos base = snowBase(level, chunk, top);
                BlockPos spot = base != null ? base : top;
                int ramp = rampLayers(level, chunk, spot, cfg);
                if (ramp > cap) {
                    addRampSnow(level, chunk, top, spot, ramp, 2, cfg);
                } else {
                    // Deeper and faster behind walls and ridges, thinner on exposed hilltops.
                    Wind.Effect wind = Wind.effect(level, chunk, spot, Wind.towardNow(level), cfg);
                    int layers = (int) wind.rate();
                    if (random.nextFloat() < wind.rate() - layers) layers++;
                    if (layers > 0) addSnow(level, chunk, top, wind.cap(cap), layers, cfg);
                }
            }
        }
        // Bare oaks and birches let half the snow through to the ground under them.
        BlockPos underBare = Canopy.bareNow() ? Canopy.groundUnderDeciduous(level, chunk, top) : null;
        if (underBare != null && random.nextFloat() < Canopy.BARE_SNOWFALL) {
            if (dustOnly) dust(level, chunk, underBare);
            else addSnow(level, chunk, underBare, cap, 1, cfg);
        }
        // Wind-blown snow lands at most snowDriftStrength of the time (less, further in), so roll
        // first and only look for a sheltered spot when the roll could succeed.
        float roll = random.nextFloat();
        if (roll >= cfg.snowDriftStrength) return;
        SnowDrifts.Drift drift = SnowDrifts.find(level, chunk, top, cfg);
        if (drift != null && roll < drift.rateFactor(cfg) && !samePile(level, chunk, drift.pos(), underBare)) {
            if (dustOnly) dust(level, chunk, drift.pos());
            else addSnow(level, chunk, drift.pos(), drift.cap(cap), 1, cfg);
        }
    }

    // ---------------------------------------------------------------- slopes

    /** As the one below, for callers without the chunk at hand. */
    public static int stepSnow(ServerLevel level, BlockPos spot, SeasonsConfig cfg) {
        return stepSnow(level, null, spot, cfg);
    }

    /**
     * If {@code spot} (where snow sits) is at the foot of a 1-block step or in a 1-block dip,
     * the most snow layers on top of the step(s) beside it; otherwise -1. A step is a full block
     * beside the spot with open air (or snow, or a small plant) on top, so walls don't count.
     */
    public static int stepSnow(ServerLevel level, LevelChunk chunk, BlockPos spot, SeasonsConfig cfg) {
        if (!cfg.snowSlopes) return -1;
        int best = -1;
        BlockPos.MutableBlockPos side = new BlockPos.MutableBlockPos();
        for (Direction d : HORIZONTAL) {
            BlockState step = read(level, chunk, side.setWithOffset(spot, d));
            if (step.isAir()) continue;
            // A full block of ground (or of snow, for the next ramp out). Not leaves, and not
            // plants like azaleas that are solid on top but get buried by the snow anyway.
            boolean solid = step.is(Blocks.SNOW) ? step.getValue(SnowLayerBlock.LAYERS) == 8
                    : step.isCollisionShapeFullBlock(level, side) && !step.is(BlockTags.LEAVES) && !isBuriedBySnow(step);
            if (!solid) continue;
            BlockState onStep = read(level, chunk, side.move(Direction.UP));
            int layers;
            if (onStep.is(Blocks.SNOW)) layers = onStep.getValue(SnowLayerBlock.LAYERS);
            else if (onStep.isAir() || isBuriedBySnow(onStep)) layers = 0;
            else continue;
            best = Math.max(best, layers);
        }
        return best;
    }

    /**
     * Snow layers needed at the foot of a step with {@code stepSnow} layers on top so you can walk
     * up it. Players step up 0.6 blocks without jumping and a snow layer stands (layers - 1) / 8
     * high, so this keeps both the climb onto the ramp and the climb off it at half a block.
     */
    public static int rampLayersFor(int stepSnow) {
        // Past 8 layers (a full block) the ramp carries on with snow stacked on top of it. A full
        // block of snow stands only 7/8 high and one layer on it adds nothing, so 9 is no higher
        // than 8: go to 10. Once the ramp is past a full block, the next column out (which now
        // has a full snow block beside it) builds a second, lower ramp, so it's two half-block climbs.
        int layers = Math.max(5, stepSnow + 4);
        if (layers == 9) layers = 10;
        return Math.min(MAX_RAMP, layers);
    }

    /** A full block of snow plus up to 4 more layers on top: enough for the deepest blizzard snow. */
    public static final int MAX_RAMP = 12;

    /**
     * Snow layers allowed at {@code spot} because it's at the foot of a step; 0 if it isn't. The
     * ramp also stays within half a block of the snow in front of it, so the climb onto the ramp
     * is never more than the step it replaces.
     */
    static int rampLayers(ServerLevel level, LevelChunk chunk, BlockPos spot, SeasonsConfig cfg) {
        int stepSnow = stepSnow(level, chunk, spot, cfg);
        if (stepSnow < 0) return 0;
        int ramp = rampLayersFor(stepSnow);
        // Layer heights stand (layers - 1) / 8, so 4 more layers is half a block higher. Past a
        // full block the second ramp out takes care of the climb onto it instead.
        if (ramp > 8) return ramp;
        BlockPos.MutableBlockPos side = new BlockPos.MutableBlockPos();
        for (Direction d : HORIZONTAL) {
            BlockState there = read(level, chunk, side.setWithOffset(spot, d));
            int front;
            if (there.is(Blocks.SNOW)) front = depth(level, chunk, side);
            else if (there.isAir() || isBuriedBySnow(there)) front = 0;
            else continue;
            ramp = Math.min(ramp, Math.max(5, front + 4));
        }
        return ramp;
    }

    /**
     * True if snow falling on this column lands here: the sky is visible from just above any
     * snow already lying at {@code top}. (A full block of snow isn't "motion blocking" for the
     * heightmap, so {@code top} can be the snow itself, and a full snow block can't see the sky.)
     */
    public static boolean openToSky(ServerLevel level, LevelChunk chunk, BlockPos top) {
        BlockPos p = top;
        for (int i = 0; i < 3 && read(level, chunk, p).is(Blocks.SNOW); i++) p = p.above();
        return level.canSeeSky(p);
    }

    /** As the one below, for callers without the chunk at hand. */
    public static BlockPos snowBase(ServerLevel level, BlockPos top) {
        return snowBase(level, null, top);
    }

    /**
     * The lowest snow block of the pile in this column (a full block of snow can have more on
     * top of it at a ramp), or null if there's no snow.
     */
    public static BlockPos snowBase(ServerLevel level, LevelChunk chunk, BlockPos top) {
        BlockPos snow = findSnow(level, chunk, top);
        if (snow == null) return null;
        BlockState below = read(level, chunk, snow.below());
        return below.is(Blocks.SNOW) && below.getValue(SnowLayerBlock.LAYERS) == 8 ? snow.below() : snow;
    }

    /**
     * True if {@code a} and {@code b} are the same snow spot: the same block, or the snow pile and
     * the air on top of it. (A drift spot is the snow block itself, but the heightmap puts the
     * ground under a tree on top of snow 2+ layers deep; without this the same snow got melted,
     * and snowed on, twice.)
     */
    public static boolean samePile(ServerLevel level, LevelChunk chunk, BlockPos a, BlockPos b) {
        if (a == null || b == null) return false;
        if (a.equals(b)) return true;
        if (a.getX() != b.getX() || a.getZ() != b.getZ()) return false;
        BlockPos baseA = snowBase(level, chunk, a), baseB = snowBase(level, chunk, b);
        return (baseA != null ? baseA : a).equals(baseB != null ? baseB : b);
    }

    /** As the one below, for callers without the chunk at hand. */
    public static int depth(ServerLevel level, BlockPos base) {
        return depth(level, null, base);
    }

    /** Layers of snow in the pile whose lowest block is {@code base}, including any stacked on a full block. */
    public static int depth(ServerLevel level, LevelChunk chunk, BlockPos base) {
        BlockState state = read(level, chunk, base);
        if (!state.is(Blocks.SNOW)) return 0;
        int layers = state.getValue(SnowLayerBlock.LAYERS);
        BlockState above = read(level, chunk, base.above());
        return layers == 8 && above.is(Blocks.SNOW) ? 8 + above.getValue(SnowLayerBlock.LAYERS) : layers;
    }

    /**
     * Adds up to {@code step} layers to the ramp at {@code base} (where the pile starts), up to
     * {@code target} layers in all. Past a full block, the extra snow stacks on top of it.
     */
    static boolean addRampSnow(ServerLevel level, LevelChunk chunk, BlockPos top, BlockPos base, int target, int step, SeasonsConfig cfg) {
        BlockState lower = read(level, chunk, base);
        int layers = lower.is(Blocks.SNOW) ? lower.getValue(SnowLayerBlock.LAYERS) : 0;
        if (layers < 8) return addSnow(level, chunk, top, Math.min(8, target), step, cfg);
        return stackSnow(level, chunk, base, target - 8, step);
    }

    /** Grows the snow sitting on the full snow block at {@code base} by up to {@code step}, to at most {@code want} layers. */
    static boolean stackSnow(ServerLevel level, LevelChunk chunk, BlockPos base, int want, int step) {
        if (want <= 0) return false;
        BlockPos up = base.above();
        BlockState state = read(level, chunk, up);
        if (state.is(Blocks.SNOW)) {
            int layers = state.getValue(SnowLayerBlock.LAYERS);
            if (layers >= want) return false;
            level.setBlockAndUpdate(up, state.setValue(SnowLayerBlock.LAYERS, Math.min(want, layers + step)));
            return true;
        }
        if (!state.isAir()) return false;
        level.setBlockAndUpdate(up, SNOW_LAYER.setValue(SnowLayerBlock.LAYERS, Math.min(want, step)));
        return true;
    }

    // ---------------------------------------------------------------- ice over seagrass

    /**
     * Seagrass reaching the water's surface: short seagrass in water one block deep, or the top
     * half of tall seagrass in water two blocks deep.
     */
    public static boolean isShallowSeagrass(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        return isShallowSeagrass(level, chunk, pos, read(level, chunk, pos));
    }

    /** As {@link #isShallowSeagrass(ServerLevel, BlockPos)}, when the block at {@code pos} is already known. */
    public static boolean isShallowSeagrass(ServerLevel level, LevelChunk chunk, BlockPos pos, BlockState state) {
        boolean tallTop = isTallSeagrassTop(state);
        if (!tallTop && !state.is(Blocks.SEAGRASS)) return false;
        if (!level.getFluidState(pos.above()).isEmpty()) return false;
        return tallTop ? read(level, chunk, pos.below()).is(Blocks.TALL_SEAGRASS) : level.getFluidState(pos.below()).isEmpty();
    }

    private static boolean isTallSeagrassTop(BlockState state) {
        return state.is(Blocks.TALL_SEAGRASS) && state.getValue(TallSeagrassBlock.HALF) == DoubleBlockHalf.UPPER;
    }

    /**
     * Vanilla only freezes plain water, so seagrass keeps shallow water open all winter. This
     * freezes it under the same rules: cold (checked by the caller), dim, and with ice growing in
     * from the edges.
     */
    private static void freezeSeagrass(ServerLevel level, LevelChunk chunk, BlockPos water) {
        if (!isShallowSeagrass(level, chunk, water)) return;
        if (level.getBrightness(LightLayer.BLOCK, water) >= 10) return;
        if (level.isWaterAt(water.west()) && level.isWaterAt(water.east())
                && level.isWaterAt(water.north()) && level.isWaterAt(water.south())) return;
        freezeWater(level, chunk, water);
    }

    /**
     * Turns water (or shallow seagrass, which is remembered) into ice. Tall seagrass loses its top
     * half to the ice; the bottom half stays as short seagrass under it until the thaw.
     */
    static void freezeWater(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        BlockState state = read(level, chunk, pos);
        if (state.is(Blocks.SEAGRASS)) BuriedPlants.remember(chunk, pos, state);
        if (isTallSeagrassTop(state)) {
            BuriedPlants.remember(chunk, pos, Blocks.TALL_SEAGRASS.defaultBlockState());
            // Ice first without updates, so the bottom half isn't knocked out on its own.
            level.setBlock(pos, Blocks.ICE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlockAndUpdate(pos.below(), Blocks.SEAGRASS.defaultBlockState());
        }
        level.setBlockAndUpdate(pos, Blocks.ICE.defaultBlockState());
    }

    /** Melts ice back into water, and brings back seagrass that was frozen into it. */
    static void meltIce(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState());
        BlockState plant = BuriedPlants.get(chunk).get(pos.asLong());
        if (plant != null && (plant.is(Blocks.SEAGRASS) || plant.is(Blocks.TALL_SEAGRASS)) && BuriedPlants.tryRestore(level, pos, plant)) {
            BuriedPlants.edit(chunk, m -> m.remove(pos.asLong()));
        }
    }

    /** Melts the snow (or thaws the dusting) lying at {@code spot}, if there is any. */
    private static void meltAt(ServerLevel level, LevelChunk chunk, BlockPos spot, Weather weather,
                               RandomSource random, SeasonsConfig cfg) {
        BlockPos snow = findSnow(level, chunk, spot);
        if (snow != null) meltStep(level, chunk, snow, weather, random, cfg);
        else thawDust(level, chunk, spot, weather, random);
    }

    /**
     * Melts snow at {@code snowPos}: on average {@link Sun#layers} layers, which depends on the
     * warmth, the sun and shade, and rain. Hot days can take several layers at once.
     */
    private static void meltStep(ServerLevel level, LevelChunk chunk, BlockPos snowPos, Weather weather,
                                 RandomSource random, SeasonsConfig cfg) {
        Sun sun = sun(level, chunk, snowPos, Canopy.bareNow());
        float layers = sun.layers(weather.warmth, weather.sky, weather.rain && !sun.roofed(), edgeDrop(level, chunk, snowPos));
        int n = (int) layers;
        if (random.nextFloat() < layers - n) n++;
        BlockPos pos = snowPos;
        for (int i = 0; i < n; i++) {
            BlockState state = read(level, chunk, pos);
            if (!state.is(Blocks.SNOW)) break;
            boolean last = state.getValue(SnowLayerBlock.LAYERS) == 1;
            meltSnowLayer(level, chunk, pos, cfg);
            // Snow stacked on a full block (at a ramp): carry on into the block below.
            if (last) {
                if (!read(level, chunk, pos.below()).is(Blocks.SNOW)) break;
                pos = pos.below();
            }
        }
    }

    /**
     * How far the snow at {@code snowPos} stands above the ground or snow beside it: the layers it
     * drops on each of its 4 sides, added up. Bare ground counts as 0 layers. Walls, water and
     * ledges don't count.
     */
    static int edgeDrop(ServerLevel level, LevelChunk chunk, BlockPos snowPos) {
        BlockState self = read(level, chunk, snowPos);
        if (!self.is(Blocks.SNOW)) return 0;
        int depth = self.getValue(SnowLayerBlock.LAYERS);
        int drop = 0;
        BlockPos.MutableBlockPos n = new BlockPos.MutableBlockPos();
        for (Direction side : HORIZONTAL) {
            BlockState beside = read(level, chunk, n.setWithOffset(snowPos, side));
            int other;
            if (beside.is(Blocks.SNOW)) {
                other = beside.getValue(SnowLayerBlock.LAYERS);
            } else if (beside.getFluidState().isEmpty() && beside.getCollisionShape(level, n).isEmpty()) {
                // Open ground (or grass and flowers) at the same level: bare, or lower snow.
                BlockState under = read(level, chunk, n.move(Direction.DOWN));
                if (!under.is(Blocks.SNOW) && !under.isFaceSturdy(level, n, Direction.UP)) continue; // a ledge
                other = 0;
            } else {
                continue; // a wall or trunk (see warmsSnow), or water
            }
            drop += Math.max(0, depth - other);
        }
        return drop;
    }

    // ---------------------------------------------------------------- dusting

    /**
     * A light dusting of snow: the grass (or podzol, mycelium) under {@code spot} shows its snowy
     * texture without a snow layer on top. It goes away when anything is placed on it or it thaws.
     */
    public static boolean dust(ServerLevel level, LevelChunk chunk, BlockPos spot) {
        BlockPos ground = spot.below();
        BlockState state = read(level, chunk, ground);
        if (!state.hasProperty(BlockStateProperties.SNOWY) || state.getValue(BlockStateProperties.SNOWY)) return false;
        if (!read(level, chunk, spot).getFluidState().isEmpty()) return false;
        // No shape updates, so nothing nearby reacts and vanilla doesn't undo it straight away.
        level.setBlock(ground, state.setValue(BlockStateProperties.SNOWY, true), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        return true;
    }

    /** As the one below, for callers without the chunk at hand. */
    public static boolean isDusted(ServerLevel level, BlockPos spot) {
        return isDusted(level, null, spot);
    }

    /** True if the ground under {@code spot} is dusted (snowy with no snow on top). */
    public static boolean isDusted(ServerLevel level, LevelChunk chunk, BlockPos spot) {
        BlockState state = read(level, chunk, spot.below());
        return state.hasProperty(BlockStateProperties.SNOWY) && state.getValue(BlockStateProperties.SNOWY)
                && !read(level, chunk, spot).is(Blocks.SNOW);
    }

    public static void undust(ServerLevel level, LevelChunk chunk, BlockPos spot) {
        BlockPos ground = spot.below();
        BlockState state = read(level, chunk, ground);
        level.setBlock(ground, state.setValue(BlockStateProperties.SNOWY, false), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    /** Dusting thaws like a thin snow layer: faster in the sun once it's above freezing. */
    private static void thawDust(ServerLevel level, LevelChunk chunk, BlockPos spot, Weather weather, RandomSource random) {
        if (!isDusted(level, chunk, spot)) return;
        Sun sun = sun(level, chunk, spot, Canopy.bareNow()); // same rules as a snow layer lying at this spot
        if (random.nextFloat() < sun.layers(weather.warmth, weather.sky, weather.rain && !sun.roofed())) undust(level, chunk, spot);
    }

    /** The surface (just above the highest block that stops movement or holds a fluid) of a random column. */
    private static BlockPos randomTop(LevelChunk chunk, RandomSource random) {
        int dx = random.nextInt(16), dz = random.nextInt(16);
        ChunkPos cp = chunk.getPos();
        return new BlockPos(cp.getMinBlockX() + dx, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, dx, dz) + 1, cp.getMinBlockZ() + dz);
    }

    /**
     * The ground in {@code top}'s column, looking past any tree leaves: the same as the surface
     * unless there's a canopy overhead. {@code chunk} must be the column's own chunk.
     */
    public static BlockPos groundUnderLeaves(LevelChunk chunk, BlockPos top) {
        return new BlockPos(top.getX(), chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, top.getX() & 15, top.getZ() & 15) + 1, top.getZ());
    }

    /**
     * Deepest pile allowed. Snow depth is the total of every snowfall minus what has melted, so
     * it isn't limited by how cold it is right now: each storm adds to the pile up to the config
     * max, and blizzards pile it higher.
     */
    public static int maxLayers(SeasonsConfig cfg, boolean blizzard) {
        return blizzard ? Math.min(8, cfg.winterSnowLayers + cfg.blizzardExtraLayers) : cfg.winterSnowLayers;
    }

    /** As the one below, for callers without the chunk at hand. */
    public static BlockPos findSnow(ServerLevel level, BlockPos top) {
        return findSnow(level, null, top);
    }

    /**
     * Snow layer in this column: thin snow sits at the heightmap top; 2+ layers block motion, so
     * the heightmap puts {@code top} just above it. Returns null if there is none.
     */
    public static BlockPos findSnow(ServerLevel level, LevelChunk chunk, BlockPos top) {
        BlockPos snow;
        if (read(level, chunk, top).is(Blocks.SNOW)) snow = top;
        else if (read(level, chunk, top.below()).is(Blocks.SNOW)) snow = top.below();
        else return null;
        // A full block of snow doesn't count for the heightmap, so snow stacked on one at a ramp
        // sits above "top". Always work on the topmost snow, so melting starts from the top.
        if (read(level, chunk, snow.above()).is(Blocks.SNOW)) snow = snow.above();
        return snow;
    }

    /** Removes one layer of snow. Brings back any plant the snow had buried once the last layer goes. */
    static void meltSnowLayer(ServerLevel level, LevelChunk chunk, BlockPos snowPos, SeasonsConfig cfg) {
        BlockState state = read(level, chunk, snowPos);
        int layers = state.getValue(SnowLayerBlock.LAYERS);
        if (layers > 1) {
            level.setBlockAndUpdate(snowPos, state.setValue(SnowLayerBlock.LAYERS, layers - 1));
        } else {
            level.removeBlock(snowPos, false);
            regrowIfWarm(level, chunk, snowPos, cfg);
            muddy(level, chunk, snowPos.below(), cfg);
        }
    }

    /** Chance that bare dirt turns to mud when the snow on it melts away. */
    private static final float MUD_CHANCE = 0.35f;

    /**
     * Snowmelt soaks bare dirt: sometimes it turns to mud. The dirt is remembered in
     * {@link BuriedPlants}, and it dries back out once it's warm and not raining.
     */
    private static void muddy(ServerLevel level, LevelChunk chunk, BlockPos ground, SeasonsConfig cfg) {
        if (!cfg.snowmeltMud) return;
        BlockState soil = read(level, chunk, ground);
        if (!soil.is(Blocks.DIRT) && !soil.is(Blocks.COARSE_DIRT)) return;
        if (!read(level, chunk, ground.above()).isAir()) return; // a plant just grew back on it
        if (BuriedPlants.get(chunk).containsKey(ground.asLong())) return;
        if (level.getRandom().nextFloat() >= MUD_CHANCE) return;
        BuriedPlants.remember(chunk, ground, soil);
        level.setBlockAndUpdate(ground, Blocks.MUD.defaultBlockState());
    }

    /** Snow and ice only melt once they feel this much above freezing (0.5°C). */
    public static final float MELT_THRESHOLD = 0.02f;
    /** Melt speed of snow in the midday sun with nothing around it (the 1.0.10 open-field speed). */
    private static final float FULL_SUN_MELT = 1.6f;
    /** Melt speed from the air alone, with no sun on the snow: at night, or under cloud. */
    private static final float AIR_MELT = 0.6f;
    /** Warm rain falling on snow melts it this many times faster than the air alone. */
    private static final float RAIN_MELT = 3f;
    /** Most layers one melt step can take, on the hottest days. */
    private static final float MAX_MELT_LAYERS = 4f;
    /** Each covered column around the snow (of the 8 in the 3x3) takes this off the sunlit melt speed. */
    private static final float SHADE_PER_COLUMN = 0.05f;
    /** No sky straight above the snow (a roof, porch or tree) multiplies the sunlit melt speed by this. */
    private static final float ROOFED = 0.5f;
    /** Each side of the snow touching a solid block (trunk, rock, wall) adds this to the sunlit melt speed. */
    private static final float WARM_SIDE = 0.10f;
    /** In the sun, each solid block beside the snow warms it by this much (0.5°C), so it can melt just below freezing. */
    private static final float WALL_WARMTH = 0.02f;
    /** On a clear night, open snow loses heat to the sky: up to this much colder (1.5°C). */
    private static final float NIGHT_CHILL = 0.06f;
    /** The sun on open snow makes it feel 5°F (2.8°C) warmer than the air with the sun low in the sky... */
    private static final float SUN_WARMTH_LOW = 5f / 1.8f / 25f;
    /** ...up to 10°F (5.6°C) warmer with the sun overhead. */
    private static final float SUN_WARMTH_HIGH = 10f / 1.8f / 25f;
    /** Each layer the snow stands above the ground or snow beside it melts it this much faster (12%)... */
    private static final float EDGE_SPEED = 0.12f;
    /** ...up to this many times faster. */
    private static final float EDGE_SPEED_MAX = 3f;
    /** Share of the edge speed-up an edge gets without sun on it (in shade, or at night). */
    private static final float EDGE_AIR = 0f;
    /** In the sun, the bare ground beside a snow edge warms it this much per layer of drop (0.1°C)... */
    private static final float EDGE_WARMTH = 0.004f;
    /** ...counting up to this many layers (1.2°C, about 2°F). */
    private static final int EDGE_WARMTH_MAX_LAYERS = 12;
    /** Most warmth snow can feel above the air: open, at noon, with solid blocks on all 4 sides. */
    public static final float MAX_FELT_BONUS = SUN_WARMTH_HIGH + 4 * WALL_WARMTH;
    /** Most extra warmth a snow edge can get from the bare ground beside it. */
    private static final float MAX_EDGE_WARMTH = EDGE_WARMTH_MAX_LAYERS * EDGE_WARMTH;

    /**
     * The sky over the snow: {@code sunshine} is how much sun is on it (0 at night or under
     * cloud, 1 in the clear midday sun), {@code sunWarmth} how much warmer than the air it makes
     * open snow feel, {@code clearNight} how much it's a clear night (when open snow chills), and
     * {@code raining} whether it's raining (or snowing) anywhere.
     */
    public record Sky(float sunshine, float sunWarmth, float clearNight, boolean raining) {
        /** The sky at this calendar time with this much rain (0..1). */
        public static Sky at(long calendarTicks, float rainLevel) {
            // Minecraft's sun rises at tick 0, is overhead at 6000 and sets at 12000.
            double dayFrac = Math.floorMod(calendarTicks, SeasonCalendar.TICKS_PER_DAY) / (double) SeasonCalendar.TICKS_PER_DAY;
            float height = (float) Math.max(0.0, Math.sin(2.0 * Math.PI * dayFrac));
            float daylight = Math.min(1f, height * 1.5f);
            float clear = 1f - Math.max(0f, Math.min(1f, rainLevel));
            float sunshine = daylight * clear;
            float warmth = sunshine * (SUN_WARMTH_LOW + (SUN_WARMTH_HIGH - SUN_WARMTH_LOW) * height);
            return new Sky(sunshine, warmth, (1f - daylight) * clear, rainLevel > 0.5f);
        }

        /** The sky right now. Kept until the clock or the rain changes, since every melt try asks. */
        public static Sky now(ServerLevel level) {
            long time = SeasonCalendar.calendarTime();
            float rain = level.getRainLevel(1f);
            Moment last = lastMoment;
            if (last == null || last.time != time || last.rain != rain) lastMoment = last = new Moment(time, rain, at(time, rain));
            return last.sky;
        }

        private record Moment(long time, float rain, Sky sky) {}

        private static volatile Moment lastMoment;
    }

    /**
     * How the sun reaches a snow spot. {@code exposure} is the open share of the 3x3 columns above
     * it (0..1); {@code overhead} how much is straight above it (1 for a roof or leafy tree, half
     * that for bare branches, 0 for open sky); {@code sunlitSpeed} is its melt speed in the midday sun.
     */
    public record Sun(float exposure, float overhead, int warmSides, float sunlitSpeed) {
        /** True if it's fully covered straight above (a roof or a leafy tree), so rain can't reach it. */
        public boolean roofed() {
            return overhead >= 1f;
        }

        /** Share of the sun's direct warmth that reaches the snow: none under a roof or leafy tree. */
        public float sunlit() {
            return exposure * (1f - overhead);
        }

        /**
         * Warmth the snow feels. In the sun, open snow feels 5-10°F warmer than the air (more
         * with the sun higher), so it starts melting below freezing. Snow with shade around it
         * gets less of that, snow under bare branches less again, and snow under a roof or a
         * leafy tree none: it feels just the air. Snow against rock or walls feels a little
         * warmer again. On a clear night, open snow loses heat to the sky.
         */
        public float felt(float warmth, Sky sky) {
            return warmth + sky.sunWarmth() * sunlit() + sky.sunshine() * warmSides * WALL_WARMTH
                    - sky.clearNight() * exposure * NIGHT_CHILL;
        }

        /**
         * The most any snow can feel under this sky, wherever it lies: in the open, with warm
         * walls all round and bare ground beside it. At or below {@link #MELT_THRESHOLD}, nothing melts.
         */
        public static float warmestFelt(float warmth, Sky sky) {
            return warmth + sky.sunWarmth() + sky.sunshine() * (4 * WALL_WARMTH + MAX_EDGE_WARMTH);
        }

        /**
         * Melt speed: the sunlit speed in the sun, falling to the air-only speed without it (shaded
         * snow melts the same day and night). Rain falling on the snow melts it faster.
         */
        public float speed(Sky sky, boolean rainedOn) {
            float dark = Math.min(sunlitSpeed, AIR_MELT);
            float speed = dark + (sunlitSpeed - dark) * sky.sunshine();
            return rainedOn ? Math.max(speed, AIR_MELT * RAIN_MELT) : speed;
        }

        /**
         * Average layers one melt step takes: none at or below freezing, then rising steadily
         * with warmth (a +12°C day melts about twice as much as a +6°C one), up to 4.
         */
        public float layers(float warmth, Sky sky, boolean rainedOn) {
            return layers(warmth, sky, rainedOn, 0);
        }

        /**
         * As {@link #layers(float, Sky, boolean)} for snow standing {@code edgeDrop} layers above
         * the ground or snow around it (see {@link #edgeDrop}). The edge of a snow patch melts
         * first: bare ground beside it soaks up the sun and warms it, and its side is open to the
         * air. So patches shrink from the edges and taper down to the grass.
         */
        public float layers(float warmth, Sky sky, boolean rainedOn, int edgeDrop) {
            // The edge melts fast mostly from the sun (on its side, and on the bare ground beside
            // it); in shade, or at night, it only gets a little from the air.
            float sunOnEdge = sky.sunshine() * sunlit();
            float felt = felt(warmth, sky) + sunOnEdge * Math.min(edgeDrop, EDGE_WARMTH_MAX_LAYERS) * EDGE_WARMTH;
            if (felt <= MELT_THRESHOLD) return 0f;
            float edge = Math.min(EDGE_SPEED_MAX, 1f + edgeDrop * EDGE_SPEED * (EDGE_AIR + (1f - EDGE_AIR) * sunOnEdge));
            return Math.min(MAX_MELT_LAYERS, felt * 4f * speed(sky, rainedOn) * edge);
        }
    }

    /**
     * Melt rules for the snow at {@code pos}, looking at the 3x3 columns above it. In the sun:
     * <ul>
     *   <li>Open sky over all 9: full speed.</li>
     *   <li>Each of the 8 surrounding columns with cover above the snow: 5% slower.</li>
     *   <li>Cover straight above the snow (roof, porch, tree): half speed.</li>
     *   <li>Each side touching a solid block: 10% faster, like snow melting away from tree
     *       trunks and rocks first.</li>
     * </ul>
     * Anything above counts as cover, leaves included, except glass and other see-through blocks.
     * When {@code bareTrees}, bare deciduous branches count as half cover.
     */
    public static Sun sun(ServerLevel level, LevelChunk chunk, BlockPos pos, boolean bareTrees) {
        return shade(level, chunk, pos).sun(bareTrees);
    }

    /**
     * What stands over and beside a snow spot, which doesn't change with the season: how many of
     * the 3x3 columns above it are covered by something solid (a roof, evergreen leaves) or only
     * by deciduous leaves, and how many of its sides touch a warm solid block. {@link #sun} turns
     * it into melt rules for trees in leaf or bare.
     */
    public record Shade(boolean solidAbove, boolean leavesAbove, int solidAround, int leavesAround, int warmSides) {
        public Sun sun(boolean bareTrees) {
            // Deciduous leaves are full cover in leaf, and part cover as bare branches.
            float leaves = bareTrees ? Canopy.BARE_SHADE : 1f;
            float above = solidAbove ? 1f : leavesAbove ? leaves : 0f;
            float shaded = solidAround + leavesAround * leaves;
            float speed = FULL_SUN_MELT * (1f - (1f - ROOFED) * above) * (1f - SHADE_PER_COLUMN * shaded) * (1f + WARM_SIDE * warmSides);
            return new Sun((9f - shaded - above) / 9f, above, warmSides, speed);
        }
    }

    public static Shade shade(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        int above = cover(level, chunk, x, y, z);
        int solidAround = 0, leavesAround = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                int cover = cover(level, chunk, x + dx, y, z + dz);
                if (cover == SOLID) solidAround++;
                else if (cover == LEAVES) leavesAround++;
            }
        }
        int warmSides = 0;
        BlockPos.MutableBlockPos side = new BlockPos.MutableBlockPos();
        for (Direction d : HORIZONTAL) {
            if (warmsSnow(level, chunk, side.setWithOffset(pos, d))) warmSides++;
        }
        return new Shade(above == SOLID, above == LEAVES, solidAround, leavesAround, warmSides);
    }

    /** Open share (0..1) of the 3x3 columns above the snow at {@code pos}. */
    public static float openness(ServerLevel level, BlockPos pos) {
        return sun(level, null, pos, Canopy.bareNow()).exposure();
    }

    private static final int OPEN = 0, LEAVES = 1, SOLID = 2;
    private static final Direction[] HORIZONTAL = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    /**
     * What blocks the sun in column x,z above height y: {@link #SOLID} for a roof or evergreen
     * leaves, {@link #LEAVES} for deciduous leaves alone (bare branches in winter), {@link #OPEN}
     * for open sky. Unloaded columns count as open.
     */
    private static int cover(ServerLevel level, LevelChunk chunk, int x, int y, int z) {
        chunk = chunkNow(level, chunk, x, z);
        if (chunk == null) return OPEN;
        int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15);
        if (top <= y) return OPEN;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(x, y, z);
        int cover = OPEN;
        for (int yy = y + 1; yy <= top; yy++) {
            BlockState state = chunk.getBlockState(m.setY(yy));
            if (state.isAir() || seeThrough(state)) continue;
            if (Canopy.deciduous(state)) cover = LEAVES;
            else if (state.isSolid() || state.is(BlockTags.LEAVES)) return SOLID;
        }
        return cover;
    }

    /** Glass, glass panes, bars and ice let the sun through (tinted glass doesn't). */
    private static boolean seeThrough(BlockState state) {
        if (state.is(Blocks.TINTED_GLASS)) return false;
        return state.is(BlockTags.IMPERMEABLE) || state.getBlock() instanceof IronBarsBlock
                || state.getBlock() instanceof StainedGlassPaneBlock || state.getBlock() instanceof IceBlock;
    }

    /** A solid block beside the snow (trunk, rock, wall) that warms it in the sun. Snow, ice and leaves don't. */
    private static boolean warmsSnow(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        chunk = chunkNow(level, chunk, pos.getX(), pos.getZ());
        if (chunk == null) return false;
        BlockState state = chunk.getBlockState(pos);
        if (state.isAir() || state.is(Blocks.SNOW) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.POWDER_SNOW)
                || state.is(BlockTags.ICE) || state.is(BlockTags.LEAVES) || seeThrough(state)) return false;
        return state.isCollisionShapeFullBlock(level, pos);
    }

    /**
     * Thaws the surface ice under {@code top} back into water, however shallow the water is.
     * With {@code fromEdges}, only ice touching something other than ice (open water, the shore)
     * melts, so ponds and lakes thaw from the edges inward.
     */
    static void thawIce(ServerLevel level, LevelChunk chunk, BlockPos top, boolean fromEdges) {
        BlockPos ice = top.below();
        if (!read(level, chunk, ice).is(Blocks.ICE)) return;
        if (fromEdges && !touchesNonIce(level, chunk, ice)) return;
        meltIce(level, chunk, ice);
    }

    private static boolean touchesNonIce(ServerLevel level, LevelChunk chunk, BlockPos ice) {
        BlockPos.MutableBlockPos side = new BlockPos.MutableBlockPos();
        for (Direction d : HORIZONTAL) {
            if (!read(level, chunk, side.setWithOffset(ice, d)).is(Blocks.ICE)) return true;
        }
        return false;
    }

    /**
     * Snow at {@code pos} just melted away. Farmland it covered comes back right away; a plant it
     * buried comes back if it's warm enough to grow.
     */
    static void regrowIfWarm(ServerLevel level, LevelChunk chunk, BlockPos pos, SeasonsConfig cfg) {
        Map<Long, BlockState> buried = BuriedPlants.get(chunk);
        BlockPos ground = pos.below();
        BlockState soil = buried.get(ground.asLong());
        if (soil != null && soil.is(Blocks.FARMLAND) && BuriedPlants.tryRestore(level, ground, soil)) {
            BuriedPlants.edit(chunk, m -> m.remove(ground.asLong()));
        }
        BlockState plant = buried.get(pos.asLong());
        if (plant == null || Temperature.celsiusAt(level, pos) < cfg.flowerBloomCelsius) return;
        if (BuriedPlants.tryRestore(level, pos, plant)) BuriedPlants.edit(chunk, m -> m.remove(pos.asLong()));
    }

    /**
     * Adds up to {@code step} layers of snow without going past {@code maxLayers}. Starts a new
     * pile on bare ground or on a small plant (which is remembered so it can grow back).
     * Returns true if anything changed.
     */
    static boolean addSnow(ServerLevel level, LevelChunk chunk, BlockPos top, int maxLayers, int step, SeasonsConfig cfg) {
        BlockPos snowPos = findSnow(level, chunk, top);
        if (snowPos != null) {
            // Snow stacked on a full block only builds up at ramps (addRampSnow).
            if (read(level, chunk, snowPos.below()).is(Blocks.SNOW)) return false;
            BlockState state = read(level, chunk, snowPos);
            int layers = state.getValue(SnowLayerBlock.LAYERS);
            if (layers >= maxLayers) return false;
            level.setBlockAndUpdate(snowPos, state.setValue(SnowLayerBlock.LAYERS, Math.min(maxLayers, layers + step)));
            return true;
        }

        BlockState here = read(level, chunk, top);
        BlockState snow = SNOW_LAYER.setValue(SnowLayerBlock.LAYERS, Math.min(maxLayers, step));
        if (!SNOW_LAYER.canSurvive(level, top)) {
            if (!coverFarmland(level, chunk, top, here, cfg)) return false;
            level.setBlockAndUpdate(top, snow);
            return true;
        }

        if (here.isAir()) {
            level.setBlockAndUpdate(top, snow);
            return true;
        }
        if (cfg.snowReplacesPlants && isBuriedBySnow(here)) {
            // Fallen leaves are seasonal, so they don't come back; everything else is remembered.
            if (!here.is(Blocks.LEAF_LITTER)) BuriedPlants.remember(chunk, top, asBuried(here));
            clearUpperHalf(level, chunk, top, here);
            level.setBlockAndUpdate(top, snow);
            return true;
        }
        return false;
    }

    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    /**
     * Clears the top half of a tall plant so it doesn't float. Without UPDATE_KNOWN_SHAPE the
     * bottom half would react to losing its top by breaking, dropping the plant as an item.
     */
    private static void clearUpperHalf(ServerLevel level, LevelChunk chunk, BlockPos pos, BlockState plant) {
        if (plant.getBlock() instanceof DoublePlantBlock && plant.hasProperty(DoublePlantBlock.HALF)
                && plant.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER
                && read(level, chunk, pos.above()).is(plant.getBlock())) {
            level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), QUIET);
        }
    }

    /**
     * Snow can't sit on farmland, so open fields would stay bare all winter. Instead the farmland
     * turns to dirt under the snow, and both it and its crop are remembered so the field comes
     * back as it was. Returns true if {@code top} is now clear for snow.
     */
    private static boolean coverFarmland(ServerLevel level, LevelChunk chunk, BlockPos top, BlockState here, SeasonsConfig cfg) {
        if (!cfg.snowReplacesPlants || !cfg.snowBuriesCrops) return false;
        BlockPos ground = top.below();
        BlockState soil = read(level, chunk, ground);
        if (!soil.is(Blocks.FARMLAND)) return false;
        boolean crop = !here.isAir();
        if (crop && !isBuriedBySnow(here)) return false;
        BuriedPlants.edit(chunk, m -> {
            m.put(ground.asLong(), soil);
            if (crop) m.put(top.asLong(), asBuried(here));
        });
        if (crop) {
            clearUpperHalf(level, chunk, top, here);
            level.setBlock(top, Blocks.AIR.defaultBlockState(), QUIET);
        }
        level.setBlock(ground, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
        return SNOW_LAYER.canSurvive(level, top);
    }

    /** What to remember for a buried plant. A stem attached to a pumpkin or melon is remembered as a grown stem. */
    private static BlockState asBuried(BlockState plant) {
        if (plant.is(Blocks.ATTACHED_MELON_STEM)) return Blocks.MELON_STEM.defaultBlockState().setValue(StemBlock.AGE, StemBlock.MAX_AGE);
        if (plant.is(Blocks.ATTACHED_PUMPKIN_STEM)) return Blocks.PUMPKIN_STEM.defaultBlockState().setValue(StemBlock.AGE, StemBlock.MAX_AGE);
        return plant;
    }

    /**
     * Small land plants snow covers: flowers, grass, ferns, bushes, shrubs (azaleas, berry
     * bushes), saplings, mushrooms, crops, and other mods' plants built the same way.
     */
    public static boolean isBuriedBySnow(BlockState state) {
        if (state.isAir() || state.isSolidRender()) return false; // air, stone, dirt: by far the usual answer
        if (state.is(BlockTags.SMALL_FLOWERS) || SNOW_BURIES.contains(state.getBlock())) return true;
        return state.getBlock() instanceof VegetationBlock && state.getFluidState().isEmpty();
    }
}
