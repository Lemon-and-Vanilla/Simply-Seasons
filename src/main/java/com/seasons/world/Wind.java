package com.seasons.world;

import com.seasons.config.SeasonsConfig;
import com.seasons.season.SeasonCalendar;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Wind during snowfall. The wind picks a direction every half day (most often from the west,
 * like the prevailing westerlies), and it moves the snow around as it falls:
 * <ul>
 *   <li>On the downwind (lee) side of a wall, fence, rock or ridge the wind drops its snow, so it
 *       piles up faster and deeper right behind the obstacle.</li>
 *   <li>On exposed hilltops and ridges the wind strips it away, so the snow stays thinner.</li>
 * </ul>
 * The direction comes from the calendar and the world seed, so chunks catching up later
 * ({@link SnowCatchUp}) see the same winds.
 */
public final class Wind {
    /** Half a day per wind direction. */
    private static final long SPELL_TICKS = SeasonCalendar.TICKS_PER_DAY / 2;
    /** How far away the land around a spot is sampled to tell if it's a hilltop. */
    private static final int RELIEF_DISTANCE = 6;
    private static final int[][] AROUND = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private Wind() {}

    /** The direction the wind blows toward at this calendar time (east = a west wind). */
    public static Direction toward(ServerLevel level, long calendarTicks) {
        long h = level.getSeed() ^ (Math.floorDiv(calendarTicks, SPELL_TICKS) * 0x9E3779B97F4A7C15L);
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        int r = (int) Math.floorMod(h, 100L);
        if (r < 40) return Direction.EAST;   // from the west
        if (r < 65) return Direction.SOUTH;  // from the north
        if (r < 85) return Direction.NORTH;  // from the south
        return Direction.WEST;               // from the east
    }

    public static Direction towardNow(ServerLevel level) {
        return toward(level, SeasonCalendar.calendarTime());
    }

    /** How the wind changes snowfall at a spot: a rate multiplier and extra (or fewer) layers allowed. */
    public record Effect(float rate, int extraLayers) {
        public static final Effect NONE = new Effect(1f, 0);

        /** The deepest snow allowed here, given the usual maximum. */
        public int cap(int usual) {
            return Math.max(1, Math.min(8, usual + extraLayers));
        }
    }

    /**
     * What the wind does at one spot for each wind direction: how sheltered it is from each side
     * (2 = a wind-blocking block right beside it, 1 = two blocks away) and how exposed it is (0..1).
     */
    public record Site(byte[] lee, float scour) {
        public Effect effect(Direction toward) {
            return Wind.effect(lee[toward.getOpposite().get2DDataValue()], scour);
        }
    }

    /**
     * Works out the wind's effect at {@code spot} (where snow lies), or null if wind is off or
     * the spot is on a treetop (snow on leaves is left as it is).
     */
    public static Site site(ServerLevel level, LevelChunk chunk, BlockPos spot, SeasonsConfig cfg) {
        if (!cfg.enableWind) return null;
        if (SeasonalWorldTicker.read(level, chunk, spot.below()).is(BlockTags.LEAVES)) return null;
        byte[] lee = new byte[4];
        for (Direction side : Direction.Plane.HORIZONTAL) lee[side.get2DDataValue()] = (byte) shelter(level, chunk, spot, side);
        return new Site(lee, scour(level, chunk, spot));
    }

    /**
     * The effect at {@code spot} with the wind blowing toward {@code toward}: what
     * {@link #site} would give for that direction, looking only at the side the wind comes from.
     */
    public static Effect effect(ServerLevel level, LevelChunk chunk, BlockPos spot, Direction toward, SeasonsConfig cfg) {
        if (!cfg.enableWind) return Effect.NONE;
        if (SeasonalWorldTicker.read(level, chunk, spot.below()).is(BlockTags.LEAVES)) return Effect.NONE;
        return effect(shelter(level, chunk, spot, toward.getOpposite()), scour(level, chunk, spot));
    }

    /** How sheltered {@code spot} is from wind coming from {@code side}: 2 = a block right beside it, 1 = two away. */
    private static int shelter(ServerLevel level, LevelChunk chunk, BlockPos spot, Direction side) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos().setWithOffset(spot, side);
        return blocksWind(level, chunk, p) ? 2 : blocksWind(level, chunk, p.move(side)) ? 1 : 0;
    }

    private static Effect effect(int shelter, float scour) {
        // Lee drifts: twice as fast and 2 layers deeper right behind an obstacle, less a block further.
        float rate = shelter == 2 ? 2f : shelter == 1 ? 1.5f : 1f;
        // Exposed hilltops: up to 60% less snow and 2 layers shallower.
        return new Effect(rate * (1f - 0.6f * scour), shelter - Math.round(2f * scour));
    }

    /** A block that sticks up out of the snow and stops the wind: a wall, fence, rock, hedge or a step up. */
    private static boolean blocksWind(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        chunk = SeasonalWorldTicker.chunkNow(level, chunk, pos.getX(), pos.getZ());
        if (chunk == null) return false;
        BlockState state = chunk.getBlockState(pos);
        if (state.isAir() || state.is(Blocks.SNOW) || state.is(Blocks.POWDER_SNOW) || !state.getFluidState().isEmpty()) return false;
        return state.isSolidRender() || !state.getCollisionShape(level, pos).isEmpty();
    }

    /**
     * 0..1: how far this spot pokes up above the land around it. 3 blocks above the average
     * ground 6 blocks out starts to count; 7 or more is fully exposed. Trees don't count as land.
     */
    private static float scour(ServerLevel level, LevelChunk chunk, BlockPos spot) {
        int sum = 0, count = 0;
        for (int[] d : AROUND) {
            int x = spot.getX() + d[0] * RELIEF_DISTANCE, z = spot.getZ() + d[1] * RELIEF_DISTANCE;
            LevelChunk there = SeasonalWorldTicker.chunkNow(level, chunk, x, z);
            if (there == null) continue;
            sum += there.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
            count++;
        }
        if (count < 4) return 0f;
        float relief = spot.getY() - sum / (float) count;
        return Math.max(0f, Math.min(1f, (relief - 2f) / 5f));
    }
}
