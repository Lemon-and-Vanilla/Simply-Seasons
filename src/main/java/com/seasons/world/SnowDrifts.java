package com.seasons.world;

import com.seasons.config.SeasonsConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Wind-blown snow. Snow doesn't only land straight down: wind carries it a few blocks in under
 * trees, overhangs, porches and cave mouths. A sheltered spot gets snow if open sky is within
 * {@code snowDriftDistance} blocks and the wind has a clear path there (through air, plants,
 * open fence gates and the like, never through walls, glass or doors). It builds up more slowly
 * than in the open, and less deep, the further in it is.
 */
public final class SnowDrifts {
    /** How far below the surface to look for sheltered ground (under a canopy or a roof). */
    private static final int SCAN_DOWN = 16;
    /** Give up on a column after this many sheltered candidates that the wind can't reach. */
    private static final int MAX_CANDIDATES = 3;
    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private SnowDrifts() {}

    /** A sheltered spot snow can blow into, {@code distance} blocks from open sky. */
    public record Drift(BlockPos pos, int distance) {
        /** Snowfall here as a fraction of snowfall in the open. */
        public float rateFactor(SeasonsConfig cfg) {
            return cfg.snowDriftStrength * (1f - (distance - 1f) / cfg.snowDriftDistance);
        }

        /** Deepest drift here, given the deepest snow allowed in the open. */
        public int cap(int openCap) {
            return Math.max(1, openCap - (distance + 1) / 2);
        }
    }

    /**
     * The highest sheltered spot in the column under {@code top} (the surface) that wind-blown
     * snow can reach, or null. The open surface itself doesn't count; regular snowfall covers it.
     */
    public static Drift find(ServerLevel level, LevelChunk chunk, BlockPos top, SeasonsConfig cfg) {
        if (!cfg.enableSnowDrifts) return null;
        BlockPos.MutableBlockPos p = top.mutable();
        int minY = Math.max(level.getMinY(), top.getY() - SCAN_DOWN);
        int candidates = 0;
        // Most of the column is solid ground or open air, so each block is read once (straight
        // from the chunk) and the costlier checks are left for the few spots that pass.
        BlockState below = chunk.getBlockState(p);
        for (int y = top.getY(); y >= minY && candidates < MAX_CANDIDATES; y--) {
            BlockState here = below;
            below = chunk.getBlockState(p.setY(y - 1));
            if (below.isAir() || !holdsSnow(here, cfg)) continue; // snow can't lie on air
            p.setY(y);
            if (level.canSeeSky(p)) continue;
            if (!here.is(Blocks.SNOW) && !SeasonalWorldTicker.SNOW_LAYER.canSurvive(level, p)) continue;
            candidates++;
            int distance = windDistance(level, chunk, p, cfg.snowDriftDistance);
            if (distance > 0) return new Drift(p.immutable(), distance);
        }
        return null;
    }

    /** Somewhere snow could be: empty, already snowy, or a small plant snow would bury. */
    private static boolean holdsSnow(BlockState state, SeasonsConfig cfg) {
        return state.isAir() || state.is(Blocks.SNOW)
                || (cfg.snowReplacesPlants && SeasonalWorldTicker.isBuriedBySnow(state));
    }

    /**
     * Blocks from {@code pos} to the nearest open-sky spot the wind can reach in a straight line
     * (diagonals count 1.5), following the ground up or down a block at a time. -1 if none
     * within {@code max}.
     */
    static int windDistance(ServerLevel level, LevelChunk chunk, BlockPos pos, int max) {
        int best = -1;
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int[] dir : DIRECTIONS) {
            boolean diagonal = dir[0] != 0 && dir[1] != 0;
            int y = pos.getY();
            for (int k = 1; k <= max; k++) {
                int cost = diagonal ? (k * 3 + 1) / 2 : k;
                if (cost > max || (best > 0 && cost >= best)) break;
                int x = pos.getX() + dir[0] * k, z = pos.getZ() + dir[1] * k;
                if (!passable(level, chunk, q.set(x, y, z))) {
                    // Step up a block if there's headroom on both sides, like a slope.
                    if (passable(level, chunk, q.set(x, y + 1, z)) && passable(level, chunk, q.set(x - dir[0], y + 1, z - dir[1]))) y++;
                    else break;
                } else if (passable(level, chunk, q.set(x, y - 1, z))) {
                    y--; // and down a block where the ground drops away
                }
                if (level.canSeeSky(q.set(x, y, z))) {
                    best = cost;
                    break;
                }
            }
        }
        return best;
    }

    /** Wind blows through anything you could walk through that isn't water or lava. */
    private static boolean passable(ServerLevel level, LevelChunk chunk, BlockPos pos) {
        BlockState state = SeasonalWorldTicker.read(level, chunk, pos);
        return state.isAir() || (state.getFluidState().isEmpty() && state.getCollisionShape(level, pos).isEmpty());
    }
}
