package com.seasons.client;

import com.seasons.client.compat.SeasonFreeMaps;
import com.seasons.config.SeasonsConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.Set;

/**
 * Wraps a leaf block's tint so that leaves under snow look frosted. A leaf counts as snowy if
 * snow is resting on it, or on the leaves above it within a few blocks (so the whole top of a
 * snow-covered canopy turns white, not just the very top layer). Fixed-color leaves like birch
 * also get the seasonal foliage tint here, since they don't go through the biome color.
 */
public final class SnowyLeafTint implements BlockTintSource {
    private static final int SCAN_UP = 4;

    private final BlockTintSource delegate;
    private final Block block;

    public SnowyLeafTint(BlockTintSource delegate, Block block) {
        this.delegate = delegate;
        this.block = block;
    }

    @Override
    public int color(BlockState state) {
        return delegate.color(state);
    }

    @Override
    public int colorInWorld(BlockState state, BlockAndTintGetter level, BlockPos pos) {
        int color = delegate.colorInWorld(state, level, pos);
        if (SeasonFreeMaps.neutralColors()) return color;
        color = seasonal(color, pos);
        if (!SeasonsConfig.get().enableSnowyLeaves) return color;
        // The leaf's model has usually just looked for snow above this very block.
        Known known = KNOWN.get();
        float frost = known.level == level && known.pos == pos.asLong() ? known.frost : frostAmount(level, pos);
        return frost > 0f ? SeasonColors.blend(color, SeasonColors.SNOW_FROST, frost) : color;
    }

    /** The color in the world with {@code frost} (from {@link #frostAmount}) already known. */
    int colorInWorld(BlockState state, BlockAndTintGetter level, BlockPos pos, float frost) {
        int color = delegate.colorInWorld(state, level, pos);
        if (SeasonFreeMaps.neutralColors()) return color;
        color = seasonal(color, pos);
        return frost > 0f ? SeasonColors.blend(color, SeasonColors.SNOW_FROST, frost) : color;
    }

    /** A leaf's seasonal color, whatever snow is on it. */
    static int withoutSnow(ClientLevel level, BlockState state, BlockPos pos) {
        BlockTintSource tint = Minecraft.getInstance().getBlockColors().getTintSource(state, 0);
        if (tint instanceof SnowyLeafTint leaf) return leaf.colorInWorld(state, level, pos, 0f);
        return tint == null ? -1 : tint.colorInWorld(state, level, pos);
    }

    /** A frost amount the model has already worked out on this thread, while it emits that leaf's quads. */
    private static final class Known {
        BlockAndTintGetter level;
        long pos;
        float frost;
    }

    private static final ThreadLocal<Known> KNOWN = ThreadLocal.withInitial(Known::new);

    /**
     * Notes the frost at {@code pos} on this thread, so tint lookups for that block don't scan
     * for snow a second time. Pair with {@link #forgetFrost} once the block's quads are out.
     */
    static void knowFrost(BlockAndTintGetter level, BlockPos pos, float frost) {
        Known known = KNOWN.get();
        known.level = level;
        known.pos = pos.asLong();
        known.frost = frost;
    }

    static void forgetFrost() {
        KNOWN.get().level = null;
    }

    @Override
    public int colorAsTerrainParticle(BlockState state, BlockAndTintGetter level, BlockPos pos) {
        int color = delegate.colorAsTerrainParticle(state, level, pos);
        return SeasonFreeMaps.neutralColors() ? color : seasonal(color, pos);
    }

    /**
     * Birch has a fixed color, so it gets the seasonal tint here rather than from the biome.
     * Then every leaf that turns in autumn (not evergreen spruce or mangrove) gets its
     * red, orange or yellow from the noise map.
     */
    private int seasonal(int color, BlockPos pos) {
        boolean birch = block == Blocks.BIRCH_LEAVES;
        if (birch) color = SeasonColors.tintFoliage(color);
        if (block == Blocks.SPRUCE_LEAVES || block == Blocks.MANGROVE_LEAVES) return color;
        return SeasonColors.autumnLeaf(color, pos.getX(), pos.getY(), pos.getZ(), birch);
    }

    @Override
    public Set<Property<?>> relevantProperties() {
        return delegate.relevantProperties();
    }

    /** 1.0 (full white tint) directly under snow, fading for leaves deeper inside the canopy; 0 if no snow above. */
    static float frostAmount(BlockAndTintGetter level, BlockPos pos) {
        try {
            return scanForSnow(level, pos);
        } catch (UnsupportedOperationException e) {
            // Some callers (e.g. Distant Horizons) pass a tint-only view that can't read blocks.
            return 0f;
        }
    }

    private static float scanForSnow(BlockAndTintGetter level, BlockPos pos) {
        BlockPos.MutableBlockPos m = pos.mutable();
        for (int i = 1; i <= SCAN_UP; i++) {
            m.move(Direction.UP);
            BlockState above = level.getBlockState(m);
            if (above.is(Blocks.SNOW) || above.is(Blocks.SNOW_BLOCK) || above.is(Blocks.POWDER_SNOW)) {
                return 1.0f - (i - 1) * 0.15f;
            }
            if (!(above.getBlock() instanceof LeavesBlock) && !above.isAir()) return 0f;
        }
        return 0f;
    }
}
