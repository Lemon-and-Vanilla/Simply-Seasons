package com.seasons.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.seasons.Legacy;
import com.seasons.SeasonsMod;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * Plain JSON config stored at config/simplyseasons.json. Missing fields fall back to defaults.
 * Temperatures use vanilla's biome scale (0.15 = freezing point, 0.8 = plains, 2.0 = desert).
 */
public class SeasonsConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static SeasonsConfig instance = new SeasonsConfig();

    // --- Calendar ---
    /** Minecraft days per season. A full year is 4x this. */
    public int daysPerSeason = 8;

    // --- Temperature model ---
    // Afternoon highs and night-time lows in plains, in °F, at the middle of each season. The
    // temperature blends smoothly from one season's numbers to the next. Other biomes keep their
    // usual difference: colder biomes are colder, and deserts and jungles are hotter with milder
    // seasons.
    public float springDayFahrenheit = 75f;
    public float springNightFahrenheit = 55f;
    public float summerDayFahrenheit = 90f;
    public float summerNightFahrenheit = 75f;
    public float autumnDayFahrenheit = 75f;
    public float autumnNightFahrenheit = 55f;
    public float winterDayFahrenheit = 30f;
    public float winterNightFahrenheit = 15f;
    /** The eight seasonal targets: day and night °F for spring, summer, autumn and winter. */
    public float[] seasonTargetsFahrenheit() {
        return new float[]{springDayFahrenheit, springNightFahrenheit, summerDayFahrenheit, summerNightFahrenheit,
                autumnDayFahrenheit, autumnNightFahrenheit, winterDayFahrenheit, winterNightFahrenheit};
    }

    /** Units the HUD, temperature monitor and /season show: "F" or "C". */
    public String temperatureUnit = "F";
    /**
     * The hottest biomes (deserts, savannas, badlands) follow these day targets in °F at mid-winter
     * and mid-summer instead of plains'. Their nights are cooler by the same amount as plains'.
     */
    public float hotBiomeWinterDayFahrenheit = 55f;
    public float hotBiomeSummerDayFahrenheit = 100f;
    /**
     * Biomes at or above this vanilla base temperature count as fully hot (deserts, savannas and
     * badlands are 2.0). Between plains (0.8) and this, biomes are partly hot: jungles (0.95) mostly.
     */
    public float tropicalThreshold = 1.0f;
    /**
     * Temperatures blend across biome borders over about this many blocks in every direction, so
     * a river in a desert stays warm, small cold patches don't make odd strips of snow, and the
     * climate changes gradually as you travel. 0 turns it off.
     */
    public int temperatureBlendRadius = 256;
    /**
     * Rain turns to snow over this many °F instead of at exactly freezing: across the band some
     * spots get snow and some rain (sleet), so the snow line fades out rather than being a hard
     * edge. The band runs from a third of it below freezing to two thirds above. 0 makes it sharp.
     */
    public float snowLineBlendFahrenheit = 6f;
    /**
     * Deserts, savannas and badlands never get rain in vanilla. With their milder seasons they
     * get rain like everywhere else. (Cold enough, they'd get snow, but the defaults never are.)
     */
    public boolean rainInDryBiomes = true;
    /** Settings file format; older files get new defaults where the meaning of a setting changed. */
    public int configVersion = 0;
    private static final int CURRENT_VERSION = 3;
    public static final int MAX_TICK_RATE = 100;

    /**
     * How strongly the weather follows the seasons: 1 = rainy springs, dry but stormy summers, long
     * grey spells in autumn, and more frequent snow with about one blizzard in an 8-day winter.
     * 0 = Minecraft's usual weather all year, up to 2 for even bigger differences.
     */
    public float seasonalWeather = 1f;
    /**
     * How strongly the length of the days follows the seasons: 1 = 12.5 minutes of day and 7.5 of
     * night at mid-summer, 8 and 12 at mid-winter. 0 = Minecraft's usual days, up to 2 for twice the
     * difference. A full day always takes 20 minutes.
     */
    public float seasonalDayLength = 1f;

    // --- World changes ---
    /** Melt surface snow and ice when it is warm enough. */
    public boolean enableMelting = true;
    /** Chance per chunk per tick of attempting a melt step (vanilla freezing uses 1/16). */
    public float meltChancePerChunkTick = 0.0625f;
    /**
     * Most snow layers that can pile up over the winter (vanilla stops at 1). Every snowfall adds
     * to the pile, whatever the temperature, until it melts or reaches this depth.
     */
    public int winterSnowLayers = 4;
    /** Chance per chunk per tick of a snowfall step while it's snowing. */
    public float snowfallChancePerChunkTick = 0.0625f;
    /**
     * How many times per tick snowfall, melting, freezing and seasonal plant changes run (1 =
     * normal speed). Set in game with /season tickrate. High values cost server performance.
     */
    public int worldTickRate = 1;
    /**
     * Falling snow buries flowers, grass, ferns, bushes, shrubs, saplings and fallen leaves,
     * replacing them with snow. They grow back in the same spot in spring.
     */
    public boolean snowReplacesPlants = true;
    /**
     * Snow also covers open farmland, crops and all. The farmland turns to dirt under the snow;
     * in spring the farmland comes back and the crops regrow at the stage they were. Farms with
     * a roof over them are never covered.
     */
    public boolean snowBuriesCrops = true;
    /** Shallow water (1 block deep) with seagrass in it freezes like open water; the seagrass comes back when it thaws. */
    public boolean iceCoversShallowSeagrass = true;
    /**
     * Snow piles up deeper at the foot of 1-block steps and in 1-block dips, so you can walk up
     * snowy slopes without jumping.
     */
    public boolean snowSlopes = true;
    /** While it snows, random grass blocks get a light dusting (their snowy look) before snow settles. */
    public boolean enableSnowDusting = true;
    /** Chance per chunk per tick of dusting a grass block while it's snowing. */
    public float snowDustingChancePerChunkTick = 0.25f;
    /** Wind blows snow a few blocks in under trees, overhangs and porches, more slowly than in the open. */
    public boolean enableSnowDrifts = true;
    /** Snowfall 1 block in from open sky, as a fraction of snowfall in the open. Less further in. */
    public float snowDriftStrength = 0.3f;
    /** How many blocks in from open sky wind-blown snow can reach. */
    public int snowDriftDistance = 4;
    /**
     * Snowstorms have a wind direction (most often from the west) that changes every half day.
     * Snow drifts deeper on the downwind side of walls, fences, rocks and ridges, and the wind
     * keeps it thinner on exposed hilltops.
     */
    public boolean enableWind = true;
    /**
     * Oak, birch, dark oak, cherry and pale oak trees count as bare from late autumn to mid
     * spring: snow falls through their branches to the ground, and they don't shade melting
     * snow. Spruce and other evergreens still catch the snow and shade it.
     */
    public boolean bareWinterTrees = true;
    /** Snow melting off bare dirt sometimes leaves mud, which dries back to dirt once it's warm and dry. */
    public boolean snowmeltMud = true;
    /** A thunderstorm where it's cold enough to snow becomes a blizzard. */
    public boolean enableBlizzards = true;
    /** How much faster snow piles up in a blizzard. */
    public float blizzardSnowfallMultiplier = 2.5f;
    /** Extra snow layers a blizzard can pile on top of the usual maximum. */
    public int blizzardExtraLayers = 2;
    /**
     * The most milliseconds per tick spent bringing newly loaded chunks up to the season (snow, melt,
     * ice), nearest chunks first. Ticks that are already running long spend less, unless chunks keep
     * piling up. Higher catches up faster when flying; lower is gentler on slow servers.
     */
    public float catchUpMillisPerTick = 10f;
    /**
     * The most Minecraft days of missed weather a chunk replays when it's brought up to the season.
     * Keeps catching up cheap when seasons are long; with the default 8-day seasons a whole year
     * is shorter than this. 0 = no limit (up to a year).
     */
    public int catchUpMaxDays = 40;

    // --- Seasonal vegetation ---
    /** Chance per chunk per tick of a vegetation step (spring flowers / autumn leaf fall). */
    public float vegetationChancePerChunkTick = 0.03f;
    /**
     * Plants buried by snow (flowers, grass, ferns...) slowly grow back in the same spot once
     * the snow melts and it's warm enough.
     */
    public boolean enableSpringFlowers = true;
    /**
     * Also sprout brand-new flowers and grass at random spots on open grass in spring/summer,
     * on top of regrowing what was buried. Off by default so meadows return as they were.
     */
    public boolean randomSpringGrowth = false;
    /** °C needed before spring flowers will bloom (and grass regrows). */
    public float flowerBloomCelsius = 8f;
    /** Flowers stop appearing once this many are within 3 blocks, so meadows stay patchy. */
    public int maxFlowersNearby = 2;
    /** Short grass buried by snow grows back in spring and summer, up to this many within 3 blocks. */
    public int maxGrassNearby = 14;
    /** Leaf litter slowly builds up under deciduous trees in autumn and rots away in spring/summer. */
    public boolean enableFallingLeaves = true;
    /** Fallen leaves land up to this many blocks out from the edge of a tree's canopy, thinning out with distance (0-8). */
    public int leafFallRadius = 5;
    /** Crops, saplings, stems and berry bushes slow or stop growing in the cold. Roofed crops are exempt. */
    public boolean enableSeasonalCrops = true;

    // --- Players ---
    /**
     * Players freeze in deep cold (leather armor and heat sources help) and tire in extreme heat.
     * Off by default: the seasons are there to look at and listen to.
     */
    public boolean enablePlayerTemperature = false;
    /** °C below which unprotected players start to freeze. */
    public float freezingPointCelsius = -12f;
    /** °C above which players lose extra hunger. */
    public float heatStrokeCelsius = 38f;

    // --- Client ---
    /** Tint grass and leaves with the season (requires periodic chunk re-render). */
    public boolean enableSeasonalColors = true;
    /** Winter grass is a patchwork of pale straw, dead brown and dull green spots instead of one even color. */
    public boolean patchyWinterGrass = true;
    /** Leaves with snow resting on them (or on the leaves above them) turn frosty white. */
    public boolean enableSnowyLeaves = true;
    /**
     * Xaero's World Map draws the world without seasons: normal grass and leaf colors, and no snow
     * or ice that only the seasons put there. It keeps a saved picture of everywhere you've been,
     * so drawing the current season would leave a patchwork of areas saved at different times.
     */
    public boolean seasonFreeWorldMap = true;
    /**
     * Distant Horizons' far terrain follows the seasons: snow, ice, and grass and leaf colors. On
     * its own it keeps showing land the way it looked when someone was last there.
     */
    public boolean farTerrainSeasons = true;
    /**
     * The least time between redraws of far terrain, in seconds. It's only redrawn when the snow or
     * the seasonal colors have changed, and less often than this where redrawing takes long.
     */
    public int farTerrainRedrawSeconds = 60;
    /** How many times per year foliage colors are refreshed. Higher = smoother but more chunk rebuilds. */
    public int colorRefreshesPerYear = 32;
    /**
     * Blizzard wind, an occasional soft breeze in the cold months, and crickets on summer nights, all
     * quieter indoors and underground. They also follow the game's Weather and Ambient volume sliders.
     */
    public boolean ambientSounds = true;
    /** Loudness of those sounds, 0 to 1. */
    public float ambientVolume = 1f;
    /** Leaves drift down from trees that drop them in autumn. */
    public boolean fallingLeafParticles = true;
    /** Fireflies over the grass on warm, clear summer nights. */
    public boolean summerFireflies = true;
    /** Show the season / temperature readout in the top-left corner. */
    public boolean showHud = true;

    public static SeasonsConfig get() {
        return instance;
    }

    public static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve(SeasonsMod.MOD_ID + ".json");
    }

    public static void load() {
        Path path = path();
        carryOver(path);
        if (Files.exists(path)) {
            try (Reader reader = Files.newBufferedReader(path)) {
                SeasonsConfig loaded = GSON.fromJson(reader, SeasonsConfig.class);
                if (loaded != null) instance = loaded;
            } catch (Exception e) {
                SeasonsMod.LOGGER.error("Failed to read {}, using defaults", path, e);
            }
        }
        instance.sanitize();
        save();
    }

    /** Changes settings on a copy, then switches to it and saves, so nothing sees half of the changes. */
    public static void edit(Consumer<SeasonsConfig> changes) {
        SeasonsConfig copy = GSON.fromJson(GSON.toJson(instance), SeasonsConfig.class);
        changes.accept(copy);
        copy.sanitize();
        instance = copy;
        save();
    }

    public static void save() {
        try {
            Files.createDirectories(path().getParent());
            try (Writer writer = Files.newBufferedWriter(path())) {
                GSON.toJson(instance, writer);
            }
        } catch (IOException e) {
            SeasonsMod.LOGGER.error("Failed to write {}", path(), e);
        }
    }

    /** Settings saved before the mod was renamed, in config/seasons.json, move to the new file. */
    private static void carryOver(Path path) {
        Path old = path.resolveSibling(Legacy.OLD_ID + ".json");
        try {
            // Another mod could use that name too: only a file with this mod's settings in it.
            if (Files.exists(path) || !Files.exists(old) || !Files.readString(old).contains("\"daysPerSeason\"")) return;
            Files.move(old, path);
            SeasonsMod.LOGGER.info("Moved the settings in {} to {}", old, path);
        } catch (IOException e) {
            SeasonsMod.LOGGER.error("Couldn't move {} to {}", old, path, e);
        }
    }

    private void sanitize() {
        daysPerSeason = Math.max(1, daysPerSeason);
        temperatureUnit = "C".equalsIgnoreCase(temperatureUnit == null ? "" : temperatureUnit.trim()) ? "C" : "F";
        colorRefreshesPerYear = Math.max(4, colorRefreshesPerYear);
        meltChancePerChunkTick = Math.max(0f, Math.min(1f, meltChancePerChunkTick));
        snowfallChancePerChunkTick = Math.max(0f, Math.min(1f, snowfallChancePerChunkTick));
        worldTickRate = Math.max(1, Math.min(MAX_TICK_RATE, worldTickRate));
        vegetationChancePerChunkTick = Math.max(0f, Math.min(1f, vegetationChancePerChunkTick));
        winterSnowLayers = Math.max(1, Math.min(8, winterSnowLayers));
        leafFallRadius = Math.max(0, Math.min(8, leafFallRadius));
        catchUpMillisPerTick = Math.max(1f, Math.min(40f, catchUpMillisPerTick));
        catchUpMaxDays = Math.max(0, catchUpMaxDays);
        farTerrainRedrawSeconds = Math.max(5, Math.min(3600, farTerrainRedrawSeconds));
        if (configVersion < 2) {
            // 1.0.6 and earlier: a 32-block blend, and the old "tropical" rule.
            temperatureBlendRadius = 256;
            tropicalThreshold = 1.0f;
        }
        // 1.0.28 and earlier: the seasons froze and tired players by default.
        if (configVersion < 3) enablePlayerTemperature = false;
        configVersion = CURRENT_VERSION;
        seasonalWeather = Math.max(0f, Math.min(2f, seasonalWeather));
        seasonalDayLength = Math.max(0f, Math.min(2f, seasonalDayLength));
        ambientVolume = Math.max(0f, Math.min(1f, ambientVolume));
        temperatureBlendRadius = Math.max(0, Math.min(512, temperatureBlendRadius));
        snowLineBlendFahrenheit = Math.max(0f, Math.min(20f, snowLineBlendFahrenheit));
        tropicalThreshold = Math.max(0.85f, tropicalThreshold);
        snowDustingChancePerChunkTick = Math.max(0f, Math.min(1f, snowDustingChancePerChunkTick));
        snowDriftStrength = Math.max(0f, Math.min(1f, snowDriftStrength));
        snowDriftDistance = Math.max(1, Math.min(8, snowDriftDistance));
        blizzardSnowfallMultiplier = Math.max(1f, Math.min(10f, blizzardSnowfallMultiplier));
        blizzardExtraLayers = Math.max(0, Math.min(7, blizzardExtraLayers));
    }
}
