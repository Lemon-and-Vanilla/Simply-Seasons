package com.seasons.client;

import com.seasons.config.SeasonsConfig;
import com.seasons.season.SeasonCalendar;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;

/**
 * Client side of blizzards (a thunderstorm where it's cold enough to snow): twice the snowflakes,
 * falling faster and blowing sideways. See {@code WeatherEffectRendererMixin}.
 */
public final class BlizzardVisuals {
    /**
     * Extra fall speed, in snow-texture heights per 512 ticks (vanilla falls 1). Whole numbers,
     * so the texture loops seamlessly when the game's 512-tick weather timer wraps.
     */
    public static final int EXTRA_FALL = 3;
    /** Sideways drift, in column widths per 512 ticks: about one block a second. */
    public static final int WIND = 24;

    private BlizzardVisuals() {}

    /** Whether snow in this world is currently blizzard snow. */
    public static boolean active(ClientLevel level, float partialTick) {
        return level != null && SeasonCalendar.isActive() && SeasonsConfig.get().enableBlizzards
                && level.getThunderLevel(partialTick) > 0.5f;
    }

    /** Whether the player is standing in a blizzard right now (for the HUD). */
    public static boolean around(ClientLevel level, BlockPos pos) {
        return active(level, 1f) && level.precipitationAt(pos) == Biome.Precipitation.SNOW;
    }
}
