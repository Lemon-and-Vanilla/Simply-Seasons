package com.seasons.season;

import com.seasons.config.SeasonsConfig;

import java.util.Locale;

/**
 * Shows temperatures in the units chosen in the config ({@code temperatureUnit}: "F" or "C").
 * Everything inside the mod works in °C; this is only for what players read.
 */
public final class TemperatureUnits {
    private TemperatureUnits() {}

    public static boolean fahrenheit() {
        return !"C".equals(SeasonsConfig.get().temperatureUnit);
    }

    /** A temperature, e.g. "75°F" or "24°C". */
    public static String format(float celsius, int decimals) {
        float v = fahrenheit() ? celsius * 9f / 5f + 32f : celsius;
        return String.format(Locale.ROOT, "%." + decimals + "f%s", v, symbol());
    }

    /** A temperature difference, e.g. "+9.0°F". */
    public static String formatChange(float celsius, int decimals) {
        float v = fahrenheit() ? celsius * 9f / 5f : celsius;
        return String.format(Locale.ROOT, "%+." + decimals + "f%s", v, symbol());
    }

    public static String symbol() {
        return fahrenheit() ? "°F" : "°C";
    }
}
