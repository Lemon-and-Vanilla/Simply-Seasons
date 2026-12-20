package com.seasons.world;

import com.seasons.season.SeasonCalendar;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

/**
 * Deserts, savannas and badlands never get rain in vanilla. With seasons their winters are mild,
 * so they get rain like anywhere else (in overworld-like dimensions; Nether biomes stay dry).
 * {@code BiomeMixin} answers {@link Biome#hasPrecipitation()} through {@link #rains}.
 */
public final class DryBiomes {
    private static volatile boolean rainInDryBiomes = true;

    private DryBiomes() {}

    /** Synced from the server's config. */
    public static void setRainInDryBiomes(boolean on) {
        rainInDryBiomes = on;
    }

    public static boolean rainInDryBiomes() {
        return rainInDryBiomes;
    }

    /** True if a biome vanilla keeps dry should get rain right now on this thread. */
    public static boolean rains() {
        if (!rainInDryBiomes || VanillaClimate.active() || !SeasonCalendar.isActive()) return false;
        Level level = TemperatureBlend.context();
        return level != null && Temperature.hasSeasons(level);
    }

    /** Vanilla's answer: does this biome ever get rain or snow? */
    public static boolean naturallyWet(Biome biome) {
        return VanillaClimate.check(biome::hasPrecipitation);
    }
}
