package com.seasons.client.compat;

import com.seasons.far.SnowForecast;
import com.seasons.mixin.BiomeAccessor;
import com.seasons.world.DryBiomes;
import com.seasons.world.LakeThaw;
import com.seasons.world.SeasonalWorldTicker;
import com.seasons.world.TemperatureBlend;
import com.seibel.distanthorizons.common.wrappers.block.BlockStateWrapper;
import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.util.FullDataPointUtil;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Puts the season's snow and ice on Distant Horizons' terrain, a column at a time, as it's drawn.
 * A column is a list of entries, each a block type with a bottom, a height and its light. Changes
 * go on a copy, so nothing Distant Horizons keeps is touched. Runs on its drawing threads.
 *
 * <p>Uses Distant Horizons' internals, so any failure switches this off ({@link FarTerrain#breakDown}).
 */
public final class DhColumns {
    /** For tests: how many columns were drawn, and how many had snow or ice added or taken away. */
    public static final AtomicLong DRAWN = new AtomicLong(), SNOWED = new AtomicLong(), CLEARED = new AtomicLong(),
            FROZEN = new AtomicLong(), THAWED = new AtomicLong();

    private DhColumns() {}

    /** {@code column} as it should look now: itself, or a changed copy. */
    public static LongArrayList inSeason(FullDataSourceV2 source, int relX, int relZ, LongArrayList column, IClientLevelWrapper level) {
        try {
            DRAWN.incrementAndGet();
            if (!(level.getWrappedMcObject() instanceof Level world)) return column;
            FarTerrain.View view = FarTerrain.viewFor(world.dimension());
            if (view == null || column == null || column.isEmpty()) return column;
            return new Column(source, column, level).inSeason(view, relX, relZ);
        } catch (Throwable t) {
            FarTerrain.breakDown(t);
            return column;
        }
    }

    private static final class Column {
        private final FullDataSourceV2 source;
        private final IClientLevelWrapper level;
        private LongArrayList entries;
        private boolean copied;

        Column(FullDataSourceV2 source, LongArrayList column, IClientLevelWrapper level) {
            this.source = source;
            this.entries = column;
            this.level = level;
        }

        LongArrayList inSeason(FarTerrain.View view, int relX, int relZ) {
            // The highest thing that isn't air.
            int top = -1, topEnd = Integer.MIN_VALUE;
            for (int i = 0; i < entries.size(); i++) {
                int end = end(i);
                if (end > topEnd && !source.mapping.getBlockStateWrapper(id(i)).isAir()) {
                    top = i;
                    topEnd = end;
                }
            }
            if (top < 0 || state(top) == null) return entries;

            Object raw = source.mapping.getBiomeWrapper(id(top)).getWrappedMcObject();
            if (!((raw instanceof Holder<?> holder ? holder.value() : raw) instanceof Biome biome)) return entries;
            if (!biome.hasPrecipitation() && !DryBiomes.rainInDryBiomes()) return entries;

            int width = 1 << source.getDataDetailLevel();
            int x = DhSectionPos.getMinCornerBlockX(source.getPos()) + relX * width;
            int z = DhSectionPos.getMinCornerBlockZ(source.getPos()) + relZ * width;
            BlockPos above = new BlockPos(x, level.getMinHeight() + topEnd, z);
            float adjust = ((BiomeAccessor) (Object) biome).seasons$getVanillaTemperature(above, view.seaLevel()) - biome.getBaseTemperature();
            TemperatureBlend.Sample climate = view.climate().at(x, z);
            if (climate == null) {
                FarTerrain.guessed();
                TemperatureBlend.Blend own = TemperatureBlend.Blend.single(biome.getBaseTemperature());
                climate = new TemperatureBlend.Sample(new TemperatureBlend.Blend[]{own, own, own, own}, new float[]{1f, 0f, 0f, 0f});
            }

            SnowForecast forecast = view.forecast();
            BlockState surface = state(top);
            if (surface.is(Blocks.ICE)) {
                if (height(top) == 1 && forecast.ice(climate, adjust, depth(top), x, z) == SnowForecast.CLEAR) {
                    become(top, Blocks.WATER.defaultBlockState());
                    THAWED.incrementAndGet();
                }
                return entries;
            }
            if (!surface.getFluidState().isEmpty()) {
                if (freezes(surface, forecast.rates()) && forecast.ice(climate, adjust, depth(top), x, z) > 0) {
                    freeze(top);
                    FROZEN.incrementAndGet();
                }
                return entries;
            }
            int snow = forecast.snow(climate, adjust, x, z);
            if (snow == SnowForecast.CLEAR) clearSnow();
            else if (snow > 0 && !surface.is(Blocks.SNOW)) addSnow(top, snow, forecast.rates());
            return entries;
        }

        // ------------------------------------------------------------ changes

        private static boolean freezes(BlockState water, SnowForecast.Rates rates) {
            if (water.is(Blocks.WATER)) return water.getFluidState().isSource();
            return rates.freezesSeagrass() && (water.is(Blocks.SEAGRASS) || water.is(Blocks.TALL_SEAGRASS));
        }

        /** Blocks of water under the surface, the top entry (water or ice) included. */
        private int depth(int top) {
            int depth = 0;
            for (int i = top; i >= 0 && depth < LakeThaw.MAX_DEPTH; i = touching(i, false)) {
                if (i != top && (state(i) == null || state(i).getFluidState().isEmpty())) break;
                depth += height(i);
            }
            return depth;
        }

        /** The top block of this water turns to ice. */
        private void freeze(int water) {
            int height = height(water);
            if (height == 1) {
                become(water, Blocks.ICE.defaultBlockState());
                return;
            }
            copy();
            long point = entries.getLong(water);
            int ice = idOf(water, Blocks.ICE.defaultBlockState());
            entries.set(water, FullDataPointUtil.setHeight(point, height - 1));
            insertAbove(water, FullDataPointUtil.setHeight(FullDataPointUtil.setBottomY(FullDataPointUtil.setId(point, ice),
                    FullDataPointUtil.getBottomY(point) + height - 1), 1));
        }

        private void addSnow(int top, int layers, SnowForecast.Rates rates) {
            // Snow buries small plants, and lies where they stood.
            int plant = -1, ground = top;
            while (ground >= 0 && state(ground) != null && SeasonalWorldTicker.isBuriedBySnow(state(ground))) {
                if (!rates.buriesPlants()) return;
                plant = ground;
                ground = touching(ground, false);
            }
            if (ground < 0 || state(ground) == null || !holdsSnow(state(ground)) || plant >= 0 && height(plant) != 1) return;
            BlockState snow = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers);
            snowyLook(ground, true);
            if (plant >= 0) {
                for (int i = top; i != plant; i = touching(i, false)) becomeAir(i);
                become(plant, snow);
            } else {
                copy();
                int air = touching(ground, true);
                int bottom = end(ground);
                // The snow is lit by the air it takes the place of.
                long light = entries.getLong(air >= 0 ? air : ground);
                long point = FullDataPointUtil.setHeight(FullDataPointUtil.setBottomY(FullDataPointUtil.setId(light, idOf(ground, snow)), bottom), 1);
                if (air >= 0 && height(air) <= 1) {
                    entries.set(air, point);
                } else {
                    if (air >= 0) entries.set(air, FullDataPointUtil.setHeight(FullDataPointUtil.setBottomY(light, bottom + 1), height(air) - 1));
                    insertAbove(ground, point);
                }
            }
            SNOWED.incrementAndGet();
        }

        private static boolean holdsSnow(BlockState state) {
            if (state.is(BlockTags.CANNOT_SUPPORT_SNOW_LAYER)) return false;
            return state.is(BlockTags.LEAVES) || state.isSolidRender() || state.is(Blocks.FARMLAND);
        }

        /** Takes away every layer of snow, on the trees and under them. What it lay on gets its light. */
        private void clearSnow() {
            boolean any = false;
            for (int i = 0; i < entries.size(); i++) {
                BlockState state = state(i);
                if (state == null || !state.is(Blocks.SNOW)) continue;
                any = true;
                long snow = entries.getLong(i);
                becomeAir(i);
                int below = touching(i, false);
                if (below < 0) continue;
                snowyLook(below, false);
                long ground = entries.getLong(below);
                ground = FullDataPointUtil.setSkyLight(ground, Math.max(FullDataPointUtil.getSkyLight(ground), FullDataPointUtil.getSkyLight(snow)));
                entries.set(below, FullDataPointUtil.setBlockLight(ground,
                        (byte) Math.max(FullDataPointUtil.getBlockLight(ground), FullDataPointUtil.getBlockLight(snow))));
            }
            if (any) CLEARED.incrementAndGet();
        }

        /** Grass has its own look under snow. */
        private void snowyLook(int i, boolean snowy) {
            BlockState state = state(i);
            if (state != null && state.hasProperty(BlockStateProperties.SNOWY) && state.getValue(BlockStateProperties.SNOWY) != snowy) {
                become(i, state.setValue(BlockStateProperties.SNOWY, snowy));
            }
        }

        // ------------------------------------------------------------ entries

        private int id(int i) {
            return FullDataPointUtil.getId(entries.getLong(i));
        }

        private int height(int i) {
            return FullDataPointUtil.getHeight(entries.getLong(i));
        }

        /** Where this entry ends, counted from the bottom of the world. */
        private int end(int i) {
            return FullDataPointUtil.getBottomY(entries.getLong(i)) + height(i);
        }

        /** The block this entry is made of, or null for air Distant Horizons has no block for. */
        private BlockState state(int i) {
            return source.mapping.getBlockStateWrapper(id(i)).getWrappedMcObject() instanceof BlockState state ? state : null;
        }

        /** The entry resting on this one, or the one it rests on; -1 if there's a gap or nothing. */
        private int touching(int i, boolean above) {
            // Entries are in order, but which end comes first is Distant Horizons' business.
            for (int j = Math.max(0, i - 1); j <= Math.min(entries.size() - 1, i + 1); j++) {
                if (j == i) continue;
                if (above ? FullDataPointUtil.getBottomY(entries.getLong(j)) == end(i)
                        : end(j) == FullDataPointUtil.getBottomY(entries.getLong(i))) return j;
            }
            return -1;
        }

        private void copy() {
            if (copied) return;
            entries = new LongArrayList(entries);
            copied = true;
        }

        /** Puts a new entry on top of entry {@code i}, keeping the list in order. */
        private void insertAbove(int i, long point) {
            boolean topFirst = entries.size() < 2
                    || FullDataPointUtil.getBottomY(entries.getLong(0)) > FullDataPointUtil.getBottomY(entries.getLong(entries.size() - 1));
            entries.add(topFirst ? i : i + 1, point);
        }

        /** The id for this block, in the same biome as entry {@code i}. */
        private int idOf(int i, BlockState state) {
            return source.mapping.addIfNotPresentAndGetId(source.mapping.getBiomeWrapper(id(i)), BlockStateWrapper.fromBlockState(state, level));
        }

        private void become(int i, BlockState state) {
            copy();
            entries.set(i, FullDataPointUtil.setId(entries.getLong(i), idOf(i, state)));
        }

        private void becomeAir(int i) {
            copy();
            entries.set(i, FullDataPointUtil.setId(entries.getLong(i),
                    source.mapping.addIfNotPresentAndGetId(source.mapping.getBiomeWrapper(id(i)), BlockStateWrapper.AIR)));
        }
    }
}
