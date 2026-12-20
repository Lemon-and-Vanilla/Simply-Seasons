package com.seasons.season;

import com.seasons.config.SeasonsConfig;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.saveddata.WeatherData;

/**
 * Gives each season its own weather. Vanilla counts down to the next change of rain and of thunder
 * at the same pace all year. Here those countdowns run faster or slower with the season: dry spells
 * pass quickly in spring, so it rains more often, and slowly in summer. The game still does the
 * switching, so {@code /weather} and saved worlds work as usual.
 *
 * <p>With 8-day seasons it comes to rain about 28% of the time in spring, 13% in summer, 18% in
 * autumn and 22% in winter (vanilla: 16% all year), thunder in most summer rains, and about one
 * blizzard a winter.
 */
public final class SeasonalWeather {
    // How fast each countdown runs compared to vanilla at the middle of spring, summer, autumn and winter.
    private static final float[] DRY_SPELL = {2.6f, 0.75f, 0.8f, 1.4f};
    private static final float[] RAIN = {1.15f, 1.3f, 0.65f, 1f};
    private static final float[] CALM = {1f, 5f, 0.7f, 1.9f};
    private static final float[] THUNDER = {1f, 0.6f, 1f, 1f};

    private SeasonalWeather() {}

    /** Once per overworld tick, after the game has counted down by one. */
    public static void tick(ServerLevel level) {
        float strength = SeasonsConfig.get().seasonalWeather;
        if (strength <= 0f || !SeasonCalendar.isActive() || !level.tickRateManager().runsNormally()) return;
        if (!level.getGameRules().get(GameRules.ADVANCE_WEATHER)) return;
        WeatherData weather = level.getWeatherData();
        if (weather.getClearWeatherTime() > 0) return; // /weather clear
        double progress = SeasonCalendar.yearProgress();
        RandomSource random = level.getRandom();
        int rain = weather.getRainTime(), thunder = weather.getThunderTime();
        int newRain = advance(rain, pace(weather.isRaining() ? RAIN : DRY_SPELL, progress, strength), random);
        int newThunder = advance(thunder, pace(weather.isThundering() ? THUNDER : CALM, progress, strength), random);
        if (newRain != rain) weather.setRainTime(newRain);
        if (newThunder != thunder) weather.setThunderTime(newThunder);
    }

    /** How fast a countdown runs at this point in the year. Strength 0 is vanilla's pace, 2 doubles the effect. */
    private static float pace(float[] perSeason, double progress, float strength) {
        float pace = SeasonCalendar.throughTheYear(perSeason, progress);
        return strength == 1f ? pace : (float) Math.pow(pace, strength);
    }

    /**
     * The countdown as it should be after a tick at this pace, the game having taken 1 off already.
     * Parts of a tick are left to chance. It stops at 1, so the game itself makes the switch.
     */
    private static int advance(int time, float pace, RandomSource random) {
        if (time <= 1) return time;
        float extra = pace - 1f;
        int whole = (int) Math.floor(extra);
        if (random.nextFloat() < extra - whole) whole++;
        return Math.max(1, time - whole);
    }
}
