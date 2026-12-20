package com.seasons.client.compat;

import com.seasons.SeasonsMod;
import com.seasons.client.SeasonsClient;
import com.seasons.config.SeasonsConfig;
import me.shedaniel.clothconfig2.api.AbstractConfigListEntry;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Every setting in config/simplyseasons.json, as a Cloth Config screen. Names and explanations are in the
 * language file, under config.seasons.&lt;setting&gt;. Only loaded when Cloth Config is installed.
 */
public final class SettingsScreen {
    private static final String KEY = "config.seasons.";

    private final ConfigEntryBuilder entries;
    private final SeasonsConfig now = SeasonsConfig.get(), defaults = new SeasonsConfig();
    /** What was changed on the screen, filled in when it's saved. */
    private final List<Consumer<SeasonsConfig>> changes = new ArrayList<>();
    private ConfigCategory category;

    private SettingsScreen(ConfigEntryBuilder entries) {
        this.entries = entries;
    }

    public static Screen create(Screen parent) {
        ConfigBuilder builder = ConfigBuilder.create().setParentScreen(parent).setTitle(Component.translatable(KEY + "title"));
        SettingsScreen screen = new SettingsScreen(builder.entryBuilder());
        screen.addAll(builder);
        builder.setSavingRunnable(screen::save);
        return builder.build();
    }

    private void addAll(ConfigBuilder builder) {
        category(builder, "calendar", true);
        whole("daysPerSeason", 1, 1000);
        percent("seasonalDayLength", 200);
        percent("seasonalWeather", 200);

        category(builder, "display", false);
        onOff("showHud");
        choice("temperatureUnit", "F", "C");
        onOff("enableSeasonalColors");
        onOff("patchyWinterGrass");
        onOff("enableSnowyLeaves");
        onOff("fallingLeafParticles");
        onOff("summerFireflies");
        onOff("ambientSounds");
        percent("ambientVolume", 100);
        onOff("farTerrainSeasons");
        whole("farTerrainRedrawSeconds", 5, 3600);
        onOff("seasonFreeWorldMap");
        whole("colorRefreshesPerYear", 4, 1000);

        category(builder, "temperature", true);
        for (String season : new String[]{"spring", "summer", "autumn", "winter"}) {
            number(season + "DayFahrenheit", -100, 200);
            number(season + "NightFahrenheit", -100, 200);
        }
        number("hotBiomeSummerDayFahrenheit", -100, 200);
        number("hotBiomeWinterDayFahrenheit", -100, 200);
        onOff("rainInDryBiomes");
        number("snowLineBlendFahrenheit", 0, 20);
        slider("temperatureBlendRadius", 0, 512);
        number("tropicalThreshold", 0.85f, 10);

        category(builder, "snow", true);
        slider("winterSnowLayers", 1, 8);
        onOff("enableMelting");
        onOff("snowReplacesPlants");
        onOff("snowBuriesCrops");
        onOff("iceCoversShallowSeagrass");
        onOff("snowSlopes");
        onOff("enableSnowDusting");
        onOff("bareWinterTrees");
        onOff("snowmeltMud");
        onOff("enableWind");
        onOff("enableSnowDrifts");
        percent("snowDriftStrength", 100);
        slider("snowDriftDistance", 1, 8);
        onOff("enableBlizzards");
        number("blizzardSnowfallMultiplier", 1, 10);
        slider("blizzardExtraLayers", 0, 7);

        category(builder, "plants", true);
        onOff("enableSpringFlowers");
        onOff("randomSpringGrowth");
        number("flowerBloomCelsius", -50, 50);
        whole("maxFlowersNearby", 0, 49);
        whole("maxGrassNearby", 0, 49);
        onOff("enableFallingLeaves");
        slider("leafFallRadius", 0, 8);
        onOff("enableSeasonalCrops");

        category(builder, "players", true);
        onOff("enablePlayerTemperature");
        number("freezingPointCelsius", -100, 100);
        number("heatStrokeCelsius", -100, 100);

        category(builder, "advanced", true);
        slider("worldTickRate", 1, SeasonsConfig.MAX_TICK_RATE);
        number("snowfallChancePerChunkTick", 0, 1);
        number("snowDustingChancePerChunkTick", 0, 1);
        number("meltChancePerChunkTick", 0, 1);
        number("vegetationChancePerChunkTick", 0, 1);
        number("catchUpMillisPerTick", 1, 40);
        whole("catchUpMaxDays", 0, 10000);
    }

    /** @param world whether the server decides these settings, rather than each player's own game */
    private void category(ConfigBuilder builder, String name, boolean world) {
        category = builder.getOrCreateCategory(Component.translatable(KEY + "category." + name));
        Minecraft client = Minecraft.getInstance();
        if (world && client.level != null && !client.hasSingleplayerServer()) {
            category.addEntry(entries.startTextDescription(
                    Component.translatable(KEY + "server_decides").withStyle(ChatFormatting.YELLOW)).build());
        }
    }

    private void onOff(String name) {
        boolean value = (Boolean) read(name, now);
        add(entries.startBooleanToggle(label(name), value).setDefaultValue((boolean) (Boolean) read(name, defaults))
                .setTooltip(tip(name)).setSaveConsumer(v -> change(name, value, v)).build());
    }

    private void whole(String name, int min, int max) {
        int value = (Integer) read(name, now);
        add(entries.startIntField(label(name), value).setDefaultValue((int) (Integer) read(name, defaults)).setMin(min).setMax(max)
                .setTooltip(tip(name)).setSaveConsumer(v -> change(name, value, v)).build());
    }

    private void slider(String name, int min, int max) {
        int value = (Integer) read(name, now);
        add(entries.startIntSlider(label(name), value, min, max).setDefaultValue((int) (Integer) read(name, defaults))
                .setTextGetter(v -> Component.literal(String.valueOf(v)))
                .setTooltip(tip(name)).setSaveConsumer(v -> change(name, value, v)).build());
    }

    private void number(String name, float min, float max) {
        float value = (Float) read(name, now);
        add(entries.startFloatField(label(name), value).setDefaultValue((float) (Float) read(name, defaults)).setMin(min).setMax(max)
                .setTooltip(tip(name)).setSaveConsumer(v -> change(name, value, v)).build());
    }

    /** A setting where 1 means normal or full, shown as a percentage. */
    private void percent(String name, int max) {
        int value = Math.round((Float) read(name, now) * 100f);
        add(entries.startIntSlider(label(name), value, 0, max).setDefaultValue(Math.round((Float) read(name, defaults) * 100f))
                .setTextGetter(v -> Component.literal(v + "%"))
                .setTooltip(tip(name)).setSaveConsumer(v -> {
                    // Left alone, it keeps its exact value rather than the rounded one.
                    if (v != value) change(name, null, v / 100f);
                }).build());
    }

    private void choice(String name, String... options) {
        String value = (String) read(name, now);
        add(entries.startSelector(label(name), options, value).setDefaultValue((String) read(name, defaults))
                .setNameProvider(v -> Component.translatable(KEY + name + "." + v))
                .setTooltip(tip(name)).setSaveConsumer(v -> change(name, value, v)).build());
    }

    private void add(AbstractConfigListEntry<?> entry) {
        category.addEntry(entry);
    }

    private static Component label(String name) {
        return Component.translatable(KEY + name);
    }

    private static Component tip(String name) {
        return Component.translatable(KEY + name + ".tip");
    }

    private void change(String name, Object before, Object after) {
        if (!after.equals(before)) changes.add(cfg -> write(name, cfg, after));
    }

    /** Saves the file and puts the changes to work at once, like /season reload. */
    private void save() {
        if (changes.isEmpty()) return;
        SeasonsConfig before = SeasonsConfig.get();
        SeasonsConfig.edit(cfg -> changes.forEach(change -> change.accept(cfg)));
        changes.clear();
        SeasonsConfig after = SeasonsConfig.get();
        if (before.enableSeasonalColors != after.enableSeasonalColors || before.patchyWinterGrass != after.patchyWinterGrass
                || before.enableSnowyLeaves != after.enableSnowyLeaves || before.colorRefreshesPerYear != after.colorRefreshesPerYear) {
            SeasonsClient.refreshColors();
        }
        IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server != null) server.execute(() -> SeasonsMod.applyConfig(server));
    }

    private static Object read(String name, SeasonsConfig from) {
        try {
            return SeasonsConfig.class.getField(name).get(from);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void write(String name, SeasonsConfig to, Object value) {
        try {
            Field field = SeasonsConfig.class.getField(name);
            field.set(to, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
