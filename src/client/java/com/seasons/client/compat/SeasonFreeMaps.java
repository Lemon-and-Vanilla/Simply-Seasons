package com.seasons.client.compat;

import com.seasons.config.SeasonsConfig;
import com.seasons.world.Temperature;
import com.seasons.world.VanillaClimate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.BlockTags;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lets world map mods (Xaero's World Map) draw the world as if there were no seasons. A map keeps
 * a saved picture of every area from when you last passed by, so drawing the current season would
 * leave a patchwork of areas saved at different times of year. Instead the map gets:
 * <ul>
 *   <li>vanilla grass and leaf colors ({@link #neutralColors()}), and</li>
 *   <li>no snow or ice that only the seasons put there ({@link #seasonalCover}), and</li>
 *   <li>vanilla's snow and ice in snowy biomes and on high peaks, even where the seasons have
 *       melted them ({@link #withVanillaCover}), so those look the same all year.</li>
 * </ul>
 */
public final class SeasonFreeMaps {
    private static final ThreadLocal<int[]> NEUTRAL = ThreadLocal.withInitial(() -> new int[1]);
    /** Map color lookups under way on any thread. Usually none, which every tint can tell at a glance. */
    private static final AtomicInteger MAPPING = new AtomicInteger();

    /** For tests: how often each hook has done something. */
    public static final AtomicLong HIDDEN_WHILE_MAPPING = new AtomicLong();
    public static final AtomicLong CLEANED_SAVED_PIXELS = new AtomicLong();
    public static final AtomicLong NEUTRAL_COLOR_CALLS = new AtomicLong();
    public static final AtomicLong PLAIN_GROUND = new AtomicLong();
    public static final AtomicLong VANILLA_COVER_ADDED = new AtomicLong();

    private SeasonFreeMaps() {}

    public static boolean enabled() {
        return SeasonsConfig.get().seasonFreeWorldMap;
    }

    /** Marks the start of a map color lookup on this thread; pair with {@link #endNeutral}. */
    public static void beginNeutral() {
        if (!enabled()) return;
        NEUTRAL.get()[0]++;
        MAPPING.incrementAndGet();
        NEUTRAL_COLOR_CALLS.incrementAndGet();
    }

    public static void endNeutral() {
        int[] depth = NEUTRAL.get();
        if (depth[0] > 0) {
            depth[0]--;
            MAPPING.decrementAndGet();
        }
    }

    /** True while a map is looking up colors on this thread: seasonal tints should stay out. */
    public static boolean neutralColors() {
        return MAPPING.get() != 0 && NEUTRAL.get()[0] > 0;
    }

    /** Snow or ice at {@code pos} that wouldn't be there without the seasons. */
    public static boolean seasonalCover(Level level, BlockState state, BlockPos pos) {
        if (!enabled() || level == null || !Temperature.hasSeasons(level)) return false;
        boolean snow = state.is(Blocks.SNOW);
        if (!snow && !state.is(Blocks.ICE)) return false;
        Biome biome = level.getBiome(pos).value();
        int sea = level.getSeaLevel();
        return snow ? !VanillaClimate.naturallySnowy(biome, pos, sea) : !VanillaClimate.naturallyFrozen(biome, pos, sea);
    }

    /**
     * What the map should see at {@code pos} (local to {@code chunk}) instead of {@code state}:
     * vanilla's snow or ice where vanilla would have them but the seasons have melted them.
     * Otherwise {@code state} itself.
     *
     * <p>Maps start each column at its top block, so they never look at the air above the
     * ground where the snow would be. Instead the top block itself (ground, leaves) is shown as
     * snow, and still water on top as ice.
     */
    public static BlockState withVanillaCover(Level level, LevelChunk chunk, BlockPos pos, BlockState state) {
        if (state.isAir() || state.is(Blocks.SNOW) || state.is(Blocks.ICE)) return state;
        if (!enabled() || level == null || !Temperature.hasSeasons(level)) return state;
        int lx = pos.getX() & 15, lz = pos.getZ() & 15;
        // The highest block that blocks movement or holds water.
        if (pos.getY() != chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, lx, lz)) return state;
        BlockPos at = new BlockPos(chunk.getPos().getMinBlockX() + lx, pos.getY(), chunk.getPos().getMinBlockZ() + lz);
        Biome biome = level.getBiome(at).value();
        if (state.is(Blocks.WATER)) {
            if (!VanillaClimate.freezes(biome, level, at)) return state;
            VANILLA_COVER_ADDED.incrementAndGet();
            return Blocks.ICE.defaultBlockState();
        }
        if (!state.getFluidState().isEmpty() || !VanillaClimate.snowsOn(biome, level, at.above())) return state;
        VANILLA_COVER_ADDED.incrementAndGet();
        return Blocks.SNOW.defaultBlockState();
    }

    /**
     * Ground under snow (grass, podzol, mycelium) turns "snowy", which maps draw without its grass
     * color. Where the snow above is seasonal, the map gets the plain block instead.
     */
    public static BlockState withoutSeasonalSnowyLook(Level level, BlockState state, BlockPos pos) {
        if (!state.hasProperty(BlockStateProperties.SNOWY) || !state.getValue(BlockStateProperties.SNOWY)) return state;
        if (!enabled() || level == null || !Temperature.hasSeasons(level)) return state;
        BlockPos above = pos.above();
        if (VanillaClimate.naturallySnowy(level.getBiome(above).value(), above, level.getSeaLevel())) return state;
        PLAIN_GROUND.incrementAndGet();
        return state.setValue(BlockStateProperties.SNOWY, false);
    }

    /**
     * For a map pixel saved earlier: what to draw instead, or null to keep it.
     * <ul>
     *   <li>Seasonal snow becomes grass and seasonal ice becomes water.</li>
     *   <li>In snowy biomes and on high peaks, bare ground or leaves (snow melted by the seasons)
     *       become snow, and open water becomes ice.</li>
     * </ul>
     * Saved pixels only know their biome and height, not what's under the snow, so grass is a
     * best guess; the pixel is redrawn exactly the next time you pass by.
     */
    public static BlockState replacementForSaved(BlockState state, ResourceKey<Biome> biomeKey, int y) {
        return replacementForSaved(state, biomeKey, y, true);
    }

    /**
     * As {@link #replacementForSaved(BlockState, ResourceKey, int)}. With {@code open} false the
     * pixel has something drawn over it (water, glass), so snow can't be lying on it.
     */
    public static BlockState replacementForSaved(BlockState state, ResourceKey<Biome> biomeKey, int y, boolean open) {
        if (!enabled() || biomeKey == null || state == null) return null;
        boolean snow = state.is(Blocks.SNOW), ice = state.is(Blocks.ICE), water = state.is(Blocks.WATER);
        boolean ground = open && !snow && !ice && !water && holdsSnow(state);
        if (!snow && !ice && !water && !ground) return null;
        Level level = Minecraft.getInstance().level;
        if (level == null || !Temperature.hasSeasons(level)) return null;
        Biome biome = level.registryAccess().lookupOrThrow(Registries.BIOME).getValue(biomeKey);
        if (biome == null) return null;
        int sea = level.getSeaLevel();
        if (snow) {
            return VanillaClimate.naturallySnowy(biome, new BlockPos(0, y, 0), sea) ? null : Blocks.GRASS_BLOCK.defaultBlockState();
        }
        if (ice) {
            return VanillaClimate.naturallyFrozen(biome, new BlockPos(0, y, 0), sea) ? null : Blocks.WATER.defaultBlockState();
        }
        if (water) {
            return VanillaClimate.naturallyFrozen(biome, new BlockPos(0, y, 0), sea) ? Blocks.ICE.defaultBlockState() : null;
        }
        // Snow would lie on top of the block, one up.
        return VanillaClimate.naturallySnowy(biome, new BlockPos(0, y + 1, 0), sea) ? Blocks.SNOW.defaultBlockState() : null;
    }

    /** A block a saved pixel shows on top that snow settles on: a full block of ground, or leaves. */
    private static boolean holdsSnow(BlockState state) {
        if (state.is(BlockTags.CANNOT_SUPPORT_SNOW_LAYER)) return false;
        return state.is(BlockTags.LEAVES) || state.isSolidRender();
    }
}
