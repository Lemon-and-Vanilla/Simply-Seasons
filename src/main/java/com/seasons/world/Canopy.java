package com.seasons.world;

import com.seasons.config.SeasonsConfig;
import com.seasons.season.SeasonCalendar;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Deciduous trees in winter. Minecraft's oaks and birches keep their leaves all year, but real
 * ones are bare from late autumn to mid spring: half the snow falls through the branches to the
 * ground, and the branches give half the shade of a leafy tree. Spruce and other evergreens keep
 * catching the snow, so the ground under them stays thin.
 */
public final class Canopy {
    /** Snowfall under bare branches, as a fraction of snowfall in the open (the branches catch the rest). */
    public static final float BARE_SNOWFALL = 0.5f;
    /** Shade from bare branches, as a fraction of the shade from a leafy tree or a roof. */
    public static final float BARE_SHADE = 0.5f;
    /** Year progress at which the leaves are off (70% through autumn) and back on (mid spring). */
    private static final double LEAVES_OFF = 0.675, LEAVES_ON = 0.125;

    private Canopy() {}

    /** Leaves of trees that drop them in winter. */
    public static boolean deciduous(BlockState state) {
        return state.is(Blocks.OAK_LEAVES) || state.is(Blocks.BIRCH_LEAVES) || state.is(Blocks.DARK_OAK_LEAVES)
                || state.is(Blocks.CHERRY_LEAVES) || state.is(Blocks.PALE_OAK_LEAVES);
    }

    /** Whether deciduous trees are bare at this calendar time. */
    public static boolean bare(long calendarTicks) {
        if (!SeasonsConfig.get().bareWinterTrees) return false;
        double progress = SeasonCalendar.progressAt(calendarTicks);
        return progress >= LEAVES_OFF || progress < LEAVES_ON;
    }

    /** Whether deciduous trees are bare right now. */
    public static boolean bareNow() {
        return SeasonCalendar.isActive() && bare(SeasonCalendar.calendarTime());
    }

    /**
     * The ground under a canopy of deciduous leaves in the column under {@code top}, or null if
     * there's no canopy, or anything else is in the way (evergreen leaves, a roof, a branch).
     */
    public static BlockPos groundUnderDeciduous(ServerLevel level, LevelChunk chunk, BlockPos top) {
        BlockPos ground = SeasonalWorldTicker.groundUnderLeaves(chunk, top);
        if (ground.getY() >= top.getY()) return null;
        boolean leaves = false;
        BlockPos.MutableBlockPos m = ground.mutable();
        for (int y = ground.getY() + 1; y < top.getY(); y++) {
            BlockState state = chunk.getBlockState(m.setY(y));
            if (state.isAir()) continue;
            if (deciduous(state)) leaves = true;
            else if (!state.is(Blocks.SNOW) && !state.getCollisionShape(level, m).isEmpty()) return null;
            else if (state.is(BlockTags.LEAVES)) return null;
        }
        return leaves ? ground : null;
    }
}
