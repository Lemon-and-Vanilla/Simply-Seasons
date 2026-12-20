package com.seasons.world;

import com.seasons.config.SeasonsConfig;
import com.seasons.mixin.BiomeAccessor;
import com.seasons.season.SeasonCalendar;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;

/** Temperature lookups shared by the server (world/player effects) and the client (HUD). */
public final class Temperature {
    /** Vanilla's snow/ice threshold in biome temperature units. */
    public static final float FREEZING = SeasonCalendar.FREEZING;

    private static final int HEAT_RADIUS = 3;
    private static final float CAVE_CELSIUS = 12f;
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    /** Width of the rain/snow band in biome temperature units (synced from the server's config). */
    private static volatile float snowLineBand = 6f * 5f / 9f / 25f;

    private Temperature() {}

    public static void setSnowLineBlendFahrenheit(float fahrenheit) {
        snowLineBand = Math.max(0f, fahrenheit) * 5f / 9f / 25f;
    }

    public static float snowLineBlendFahrenheit() {
        return snowLineBand * 25f * 9f / 5f;
    }

    /**
     * How far above freezing (in biome temperature units, may be negative) it can be in this
     * column and still snow rather than rain. Each column gets its own fixed point in the band, so
     * as it warms through the band fewer and fewer columns snow: rain and snow mix (sleet), and
     * snow on the ground thins out instead of ending at a hard line. The band runs from a third
     * below freezing to two thirds above, since wet snow still falls a little above freezing.
     */
    public static float snowLineOffset(int x, int z) {
        float band = snowLineBand;
        if (band <= 0f) return 0f;
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ 0x5DEECE66DL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        float u = (h >>> 40) / (float) (1 << 24);
        return (u - 1f / 3f) * band;
    }

    /** True if precipitation here falls as snow at this temperature. */
    public static boolean snowsAt(float temperature, BlockPos pos) {
        return temperature < FREEZING + snowLineOffset(pos.getX(), pos.getZ());
    }

    /** Overworld-like dimensions (open sky, no ceiling) have seasons; the Nether and End don't. */
    public static boolean hasSeasons(Level level) {
        DimensionType type = level.dimensionType();
        return type.hasSkyLight() && !type.hasCeiling();
    }

    /**
     * Temperature at a position: the biome's, blended with the biomes around it, including height
     * falloff and the current season.
     */
    public static float at(Level level, BlockPos pos) {
        return at(level, level.getBiome(pos).value(), pos);
    }

    /** As {@link #at(Level, BlockPos)}, for callers that already looked up the biome at {@code pos}. */
    public static float at(Level level, Biome biome, BlockPos pos) {
        BiomeAccessor access = (BiomeAccessor) (Object) biome;
        int seaLevel = level.getSeaLevel();
        if (SeasonCalendar.isActive() && TemperatureBlend.radius() > 0 && hasSeasons(level) && !VanillaClimate.active()) {
            // What BiomeMixin would work out, without going through vanilla's per-thread cache.
            return TemperatureBlend.apply(level, access.seasons$getVanillaTemperature(pos, seaLevel), biome.getBaseTemperature(), pos);
        }
        Level previous = TemperatureBlend.context();
        if (previous == level) return access.seasons$getTemperature(pos, seaLevel);
        TemperatureBlend.setContext(level);
        try {
            return access.seasons$getTemperature(pos, seaLevel);
        } finally {
            TemperatureBlend.setContext(previous);
        }
    }

    /**
     * The parts of the temperature here that don't change over time: {@code still} is the
     * temperature without any season, and {@code blend} says which biomes' seasonal offsets to
     * average. Temperature at any moment = still + blend-weighted offsets at that moment.
     */
    public record Climate(float still, TemperatureBlend.Sample blend) {}

    public static Climate climate(Level level, BlockPos pos) {
        return climate(level, level.getBiome(pos).value(), pos);
    }

    /** As {@link #climate(Level, BlockPos)}, for callers that already looked up the biome at {@code pos}. */
    public static Climate climate(Level level, Biome biome, BlockPos pos) {
        float vanilla = ((BiomeAccessor) (Object) biome).seasons$getVanillaTemperature(pos, level.getSeaLevel());
        TemperatureBlend.Sample blend = TemperatureBlend.sampleAt(level, pos);
        return new Climate(vanilla - biome.getBaseTemperature() + blend.meanBase(), blend);
    }

    public static float celsiusAt(Level level, BlockPos pos) {
        return SeasonCalendar.toCelsius(at(level, pos));
    }

    /** True if something solid is overhead, e.g. a greenhouse roof or a cave ceiling. */
    public static boolean isSheltered(Level level, BlockPos pos) {
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ()) > pos.getY() + 1;
    }

    /**
     * What a player actually feels: air temperature, softened underground, plus nearby heat
     * sources and insulating clothing.
     */
    public static float feltCelsius(Player player) {
        return feltBreakdown(player).felt();
    }

    /**
     * The temperature to show the player. With the effects on players off it's just the air around
     * them (milder underground), whatever they wear or stand next to.
     */
    public static float shownCelsius(Player player) {
        FeltBreakdown felt = feltBreakdown(player);
        return SeasonsConfig.get().enablePlayerTemperature ? felt.felt() : felt.air() + felt.caveAdjust();
    }

    /**
     * Each step of the felt-temperature calculation, in °C, so it can be shown in the debug
     * monitor. {@code felt} is the final value used by player effects and the HUD.
     */
    public record FeltBreakdown(float air, float caveAdjust, float heat, int insulationPieces,
                                float insulationBonus, float waterPenalty, float felt) {}

    public static FeltBreakdown feltBreakdown(Player player) {
        Level level = player.level();
        BlockPos pos = player.blockPosition();
        float air = celsiusAt(level, pos);
        float celsius = air;

        // Deep underground the seasons fade away toward a constant cave temperature.
        float caveAdjust = 0f;
        if (isSheltered(level, pos) && pos.getY() < level.getSeaLevel() - 8) {
            caveAdjust = (celsius * 0.3f + CAVE_CELSIUS * 0.7f) - celsius;
            celsius += caveAdjust;
        }

        float heat = heatFromSurroundings(level, pos);
        celsius += heat;

        int insulation = 0;
        for (EquipmentSlot slot : ARMOR) {
            if (player.getItemBySlot(slot).is(ItemTags.FREEZE_IMMUNE_WEARABLES)) insulation++;
        }
        // Warm clothes only help when it's cold.
        float insulationBonus = 0f;
        if (celsius < 15f) {
            insulationBonus = Math.min(15f, celsius + insulation * 5f) - celsius;
            celsius += insulationBonus;
        }

        float waterPenalty = 0f;
        if (player.isInWater() && celsius < 20f) {
            waterPenalty = -6f;
            celsius += waterPenalty;
        }
        return new FeltBreakdown(air, caveAdjust, heat, insulation, insulationBonus, waterPenalty, celsius);
    }

    /** Warmth from fires, campfires, lava, magma and lit furnaces nearby. Falls off with distance. */
    public static float heatFromSurroundings(Level level, BlockPos center) {
        float best = 0f;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -HEAT_RADIUS; dx <= HEAT_RADIUS; dx++) {
            for (int dy = -HEAT_RADIUS + 1; dy <= HEAT_RADIUS; dy++) {
                for (int dz = -HEAT_RADIUS; dz <= HEAT_RADIUS; dz++) {
                    m.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    float heat = heatOf(level.getBlockState(m));
                    if (heat <= 0) continue;
                    float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                    float falloff = Math.max(0f, 1f - dist / (HEAT_RADIUS + 1.5f));
                    best = Math.max(best, heat * falloff);
                }
            }
        }
        return best;
    }

    private static float heatOf(BlockState state) {
        if (state.isAir() || state.isSolidRender() && !state.is(Blocks.MAGMA_BLOCK)
                && !(state.getBlock() instanceof AbstractFurnaceBlock)) return 0f; // air, stone, dirt...
        if (state.is(BlockTags.FIRE)) return 30f;
        if (state.is(Blocks.LAVA)) return 35f;
        if (state.is(BlockTags.CAMPFIRES) && state.getValue(CampfireBlock.LIT)) return 30f;
        if (state.is(Blocks.MAGMA_BLOCK)) return 12f;
        if (state.getBlock() instanceof AbstractFurnaceBlock && state.getValue(AbstractFurnaceBlock.LIT)) return 20f;
        return 0f;
    }
}
