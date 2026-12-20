package com.seasons.client.compat;

import com.seasons.client.SeasonColors;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Patchy winter grass on Distant Horizons' terrain. It looks up one grass color per biome, at 0,0,
 * and uses it everywhere. So that lookup gets the color without patches, and the patches go on top
 * for each column it draws.
 */
public final class DhGrass {
    /** Blocks Distant Horizons has asked a grass color for. */
    private static final Set<BlockState> GRASS_COLORED = ConcurrentHashMap.newKeySet();

    /** For the tests: how many columns got their own winter grass color. */
    public static final AtomicLong PATCHED = new AtomicLong();

    private DhGrass() {}

    public static void grassColored(BlockState state) {
        GRASS_COLORED.add(state);
    }

    /** The grass color of a column {@code width} blocks wide with its corner at x,z. Other blocks keep theirs. */
    public static int patchy(BlockState state, int color, int x, int z, int width) {
        if (!SeasonColors.grassIsPatchy() || !GRASS_COLORED.contains(state)) return color;
        PATCHED.incrementAndGet();
        return SeasonColors.farWinterGrass(color, x + width / 2, z + width / 2, width);
    }
}
