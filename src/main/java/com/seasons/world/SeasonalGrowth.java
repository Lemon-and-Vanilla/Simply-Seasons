package com.seasons.world;

import com.seasons.config.SeasonsConfig;
import com.seasons.season.SeasonCalendar;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

/**
 * Plant growth follows local temperature: full speed when warm, slower when cool, dormant
 * below freezing. Anything with a roof over it (greenhouses) grows normally year-round.
 */
public final class SeasonalGrowth {
    private SeasonalGrowth() {}

    public static boolean shouldSkipGrowth(ServerLevel level, BlockPos pos, RandomSource random) {
        if (!SeasonsConfig.get().enableSeasonalCrops || !SeasonCalendar.isActive()) return false;
        if (!Temperature.hasSeasons(level)) return false;
        if (Temperature.isSheltered(level, pos)) return false;
        return random.nextFloat() >= growthChance(Temperature.celsiusAt(level, pos));
    }

    /** 0..1 multiplier on growth ticks for a given temperature in °C. */
    public static float growthChance(float celsius) {
        if (celsius < 0f) return 0f;          // frozen: dormant
        if (celsius < 8f) return 0.25f;       // cold snap
        if (celsius < 14f) return 0.6f;       // cool spring/autumn
        if (celsius > 40f) return 0.6f;       // scorching
        return 1f;
    }
}
