package com.seasons.client;

import com.seasons.config.SeasonsConfig;
import com.seasons.season.Season;
import com.seasons.season.SeasonCalendar;
import com.seasons.season.TemperatureUnits;
import com.seasons.world.Temperature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Small top-left readout: season, day, and the temperature. */
public final class SeasonHud {
    /** The temperature line, rebuilt twice a second. Null when there's nothing to show. */
    private static Component temperatureLine;
    /** The season line, rebuilt when the day changes. */
    private static Component seasonLine;
    private static Season shownSeason;
    private static int shownDay, shownDays;

    private SeasonHud() {}

    static void tick(Minecraft client) {
        if (client.player == null || client.player.tickCount % 10 != 0) return;
        if (!Temperature.hasSeasons(client.level)) {
            temperatureLine = null;
            return;
        }
        float felt = Temperature.shownCelsius(client.player);
        MutableComponent line = Component.literal(TemperatureUnits.format(felt, 0)).withColor(colorFor(felt));
        if (BlizzardVisuals.around(client.level, client.player.blockPosition())) {
            line.append(Component.literal(" · Blizzard").withColor(0xCFE8FF));
        }
        temperatureLine = line;
    }

    static void render(GuiGraphicsExtractor gui) {
        Minecraft client = Minecraft.getInstance();
        if (!SeasonsConfig.get().showHud || !SeasonCalendar.isActive() || client.player == null) return;
        if (client.getDebugOverlay().showDebugScreen()) return;

        Season season = SeasonCalendar.season();
        int day = SeasonCalendar.dayOfSeason(), days = SeasonCalendar.daysPerSeason();
        if (seasonLine == null || season != shownSeason || day != shownDay || days != shownDays) {
            String name = season.id().substring(0, 1).toUpperCase() + season.id().substring(1);
            seasonLine = Component.translatableWithFallback(season.translationKey(), name).withStyle(season.color())
                    .append(Component.literal(String.format(" · Day %d/%d", day, days)).withColor(0xAAAAAA));
            shownSeason = season;
            shownDay = day;
            shownDays = days;
        }
        gui.text(client.font, seasonLine, 4, 4, 0xFFFFFFFF, true);
        Component temperature = temperatureLine;
        if (temperature != null) gui.text(client.font, temperature, 4, 14, 0xFFFFFFFF, true);
    }

    /** Blue when freezing, white when mild, orange/red when hot. */
    static int colorFor(float c) {
        SeasonsConfig cfg = SeasonsConfig.get();
        if (c <= cfg.freezingPointCelsius) return 0x4FA3FF;
        if (c <= 0f) return 0x9FD4FF;
        if (c < 25f) return 0xFFFFFF;
        if (c < cfg.heatStrokeCelsius) return 0xFFB347;
        return 0xFF5533;
    }
}
