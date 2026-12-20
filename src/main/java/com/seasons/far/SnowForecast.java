package com.seasons.far;

import com.seasons.config.SeasonsConfig;
import com.seasons.season.SeasonCalendar;
import com.seasons.season.WeatherHistory;
import com.seasons.world.LakeThaw;
import com.seasons.world.SeasonalWorldTicker;
import com.seasons.world.Temperature;
import com.seasons.world.TemperatureBlend;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How much snow and ice there should be at one moment, anywhere, judging by the weather log alone.
 * Used to draw far terrain nobody has loaded ({@code FarTerrain} on the client).
 *
 * <p>It replays the weather the way {@code SnowCatchUp} does for a chunk that loads, with the same
 * rates, but for an open spot with nothing around it: no shade, wind or ramps. Nobody knows what
 * lay there when the log starts, so each replay runs twice, from bare ground and from deep snow.
 * Nearly always both end up the same; where they don't, the terrain is left as it was stored.
 *
 * <p>Millions of columns ask, but only their climate matters, so answers are kept per blend of
 * biomes, height adjustment and place in the rain/snow band. Safe to use from several threads.
 */
public final class SnowForecast {
    /** Replay resolution, as for chunks: 1/24 of a day. */
    private static final long STEP_TICKS = 1000L;
    /** The most days looked back, even where chunks replay more. */
    private static final int MAX_DAYS = 40;
    /** How finely a spot's height adjustment is told apart (0.3°C), from -0.5 to +0.5. */
    private static final float ADJUST_STEP = 0.0125f;
    private static final int ADJUST_ZERO = 40, ADJUST_BUCKETS = 2 * ADJUST_ZERO + 1;
    /** The rain/snow band is cut into this many parts ({@link Temperature#snowLineOffset}). */
    private static final int LINES = 4;
    /** Ice is sorted by how long it lasts ({@link LakeThaw#melts}) into this many kinds, each lasting longer by the same factor. */
    private static final int ICE_KINDS = 18;
    private static final float ICE_SHORTEST = 0.15f, ICE_LONGEST = 120f;

    /** The server's settings that decide how fast snow and ice come and go, per tick. */
    public record Rates(float snow, float vanillaSnow, float melt, float freeze, boolean blizzards, float blizzardSpeed,
                        int maxLayers, int blizzardMaxLayers, boolean freezesSeagrass, boolean buriesPlants, int days) {
        public static Rates current() {
            SeasonsConfig cfg = SeasonsConfig.get();
            float speed = SeasonalWorldTicker.speed();
            // Chances per chunk tick; each picks one of the chunk's 256 columns.
            float vanilla = 1f / 16f / 256f;
            return new Rates(cfg.snowfallChancePerChunkTick / 256f * speed, vanilla,
                    cfg.enableMelting ? cfg.meltChancePerChunkTick / 256f * speed : 0f, vanilla * speed,
                    cfg.enableBlizzards, cfg.blizzardSnowfallMultiplier, SeasonalWorldTicker.maxLayers(cfg, false),
                    SeasonalWorldTicker.maxLayers(cfg, true), cfg.iceCoversShallowSeagrass, cfg.snowReplacesPlants,
                    cfg.catchUpMaxDays > 0 ? Math.min(MAX_DAYS, cfg.catchUpMaxDays) : MAX_DAYS);
        }
    }

    /** What a replay says about one climate, from bare ground (or open water) and from deep snow (or ice). */
    private static final class Spot {
        final float low, high;
        /** Roughly how many columns asked. Threads may lose each other's counts: it's only a weight. */
        int uses;

        Spot(float low, float high) {
            this.low = low;
            this.high = high;
        }
    }

    /**
     * The answers for one blend of biomes, by height adjustment and part of the band (or kind of ice).
     * Plain arrays shared between threads: a spot never changes its answer once made, and a thread
     * that doesn't see another's yet works out the same one again.
     */
    private static final class Climate {
        final Spot[][] snow = new Spot[ADJUST_BUCKETS][];
        final Spot[][] ice = new Spot[ADJUST_BUCKETS][];
    }

    /** What to do with a spot: leave it as stored, clear it, or (above 0) cover it with that many layers of snow, or ice. */
    public static final int KEEP = -1, CLEAR = 0;

    private final Rates rates;
    private final int steps;
    private final float[] length, seasonal, daily;
    private final double[] progress;
    private final boolean[] raining, blizzard;
    private final SeasonalWorldTicker.Sky[] sky;
    /** For each step, the first step from there on with rain or snow falling ({@link #steps} if none). */
    private final int[] nextStorm;
    private final SeasonalWorldTicker.Sun open = new SeasonalWorldTicker.Shade(false, false, 0, 0, 0).sun(false);
    private final Map<TemperatureBlend.Blend, Climate> climates = new ConcurrentHashMap<>();
    private final ThreadLocal<Offsets> offsets = ThreadLocal.withInitial(Offsets::new);

    /** The seasonal offsets of the blend a thread asked about last. */
    private static final class Offsets {
        TemperatureBlend.Blend blend;
        float[] values;
    }

    /** @param now the world's game time, the moment to forecast */
    public SnowForecast(List<WeatherHistory.Segment> weather, Rates rates, long now) {
        this.rates = rates;
        List<WeatherHistory.Step> list = WeatherHistory.steps(weather, now - rates.days() * SeasonCalendar.TICKS_PER_DAY, now, STEP_TICKS);
        int n = steps = list.size();
        length = new float[n];
        seasonal = new float[n];
        daily = new float[n];
        progress = new double[n];
        raining = new boolean[n];
        blizzard = new boolean[n];
        sky = new SeasonalWorldTicker.Sky[n];
        nextStorm = new int[n + 1];
        for (int i = 0; i < n; i++) {
            WeatherHistory.Step step = list.get(i);
            length[i] = step.length();
            raining[i] = step.raining();
            blizzard[i] = rates.blizzards() && step.thundering();
            sky[i] = SeasonalWorldTicker.Sky.at(step.calendar(), step.raining() ? 1f : 0f);
            progress[i] = SeasonCalendar.progressAt(step.calendar());
            seasonal[i] = SeasonCalendar.computeSeasonalOffset(progress[i]);
            daily[i] = SeasonCalendar.dailyOffsetAt(step.calendar(), progress[i]);
        }
        nextStorm[n] = n;
        for (int i = n - 1; i >= 0; i--) nextStorm[i] = raining[i] ? i : nextStorm[i + 1];
    }

    public Rates rates() {
        return rates;
    }

    /**
     * Snow at a spot between these four climate cells. {@code adjust} is how far the spot's own
     * temperature is from its biome's (height, frozen ocean patches).
     */
    public int snow(TemperatureBlend.Sample around, float adjust, int x, int z) {
        return verdict(around, bucket(adjust), line(x, z));
    }

    /** Ice on still water this deep at a spot: {@link #KEEP}, {@link #CLEAR} or 1. */
    public int ice(TemperatureBlend.Sample around, float adjust, int depth, int x, int z) {
        double lasting = Math.log(LakeThaw.melts(depth, x, z) / ICE_SHORTEST) / Math.log(ICE_LONGEST / ICE_SHORTEST);
        return verdict(around, bucket(adjust), -1 - Math.clamp(Math.round(lasting * (ICE_KINDS - 1)), 0, ICE_KINDS - 1));
    }

    /** {@code line} is the part of the rain/snow band, or -1 minus the kind of ice to ask about that. */
    private int verdict(TemperatureBlend.Sample around, int adjust, int line) {
        TemperatureBlend.Blend[] cells = around.cells();
        if (cells[0] == cells[1] && cells[0] == cells[2] && cells[0] == cells[3]) {
            Spot spot = spot(cells[0], adjust, line);
            spot.uses++;
            return verdict(spot.low, spot.high);
        }
        float low = 0f, high = 0f;
        for (int i = 0; i < 4; i++) {
            float weight = around.weights()[i];
            if (weight <= 0f) continue;
            Spot spot = spot(cells[i], adjust, line);
            spot.uses++;
            low += weight * spot.low;
            high += weight * spot.high;
        }
        return verdict(low, high);
    }

    private static int verdict(float low, float high) {
        if (low >= 0.5f) return Math.max(1, Math.min(8, Math.round(low)));
        return high < 0.5f ? CLEAR : KEEP;
    }

    private static int bucket(float adjust) {
        return Math.max(0, Math.min(ADJUST_BUCKETS - 1, Math.round(adjust / ADJUST_STEP) + ADJUST_ZERO));
    }

    /** Which part of the rain/snow band this column is in: the same fixed place it has when it's loaded. */
    private static int line(int x, int z) {
        float band = band();
        if (band <= 0f) return 0;
        return Math.max(0, Math.min(LINES - 1, (int) ((Temperature.snowLineOffset(x, z) / band + 1f / 3f) * LINES)));
    }

    private static float band() {
        return Temperature.snowLineBlendFahrenheit() * 5f / 9f / 25f;
    }

    private Spot spot(TemperatureBlend.Blend blend, int adjust, int line) {
        Climate climate = climates.get(blend);
        if (climate == null) climate = climates.computeIfAbsent(blend, b -> new Climate());
        if (line < 0) {
            Spot[] kinds = climate.ice[adjust];
            if (kinds == null) climate.ice[adjust] = kinds = new Spot[ICE_KINDS];
            Spot spot = kinds[-1 - line];
            return spot != null ? spot : (kinds[-1 - line] = replayIce(blend, adjust, -1 - line));
        }
        Spot[] lines = climate.snow[adjust];
        if (lines == null) climate.snow[adjust] = lines = new Spot[LINES];
        Spot spot = lines[line];
        return spot != null ? spot : (lines[line] = replaySnow(blend, adjust, line));
    }

    /** The blend's seasonal offset at every step. */
    private float[] offsets(TemperatureBlend.Blend blend) {
        Offsets mine = offsets.get();
        if (mine.blend == blend) return mine.values;
        if (mine.values == null) mine.values = new float[steps];
        Arrays.fill(mine.values, 0f);
        float[] bases = blend.bases(), shares = blend.weights();
        for (int k = 0; k < bases.length; k++) {
            for (int i = 0; i < steps; i++) {
                mine.values[i] += shares[k] * SeasonCalendar.offsetFrom(bases[k], seasonal[i], daily[i], progress[i]);
            }
        }
        mine.blend = blend;
        return mine.values;
    }

    /** How far above freezing it is here without any season. */
    private static float stillWarmth(TemperatureBlend.Blend blend, int adjust) {
        return (adjust - ADJUST_ZERO) * ADJUST_STEP + blend.meanBase() - Temperature.FREEZING;
    }

    /** The open-ground part of {@code SnowCatchUp.replaySpot}. */
    private Spot replaySnow(TemperatureBlend.Blend blend, int adjust, int line) {
        float base = stillWarmth(blend, adjust);
        float snowLine = ((line + 0.5f) / LINES - 1f / 3f) * band();
        float[] offsets = offsets(blend);
        float meltAbove = SeasonalWorldTicker.MELT_THRESHOLD - SeasonalWorldTicker.MAX_FELT_BONUS;
        float low = 0f, high = Math.max(rates.maxLayers(), rates.blizzardMaxLayers());
        for (int i = 0; i < steps; i++) {
            if (high <= 0f) {
                i = nextStorm[i]; // bare either way: nothing happens until the next storm
                if (i >= steps) break;
            }
            float warmth = base + offsets[i];
            float dt = length[i];
            if (raining[i] && warmth < snowLine) {
                int cap = blizzard[i] ? rates.blizzardMaxLayers() : rates.maxLayers();
                float rate = rates.snow() * SeasonalWorldTicker.snowSpeed(warmth) * (blizzard[i] ? rates.blizzardSpeed() : 1f);
                if (low < cap) low = Math.min(cap, low + (rate + (low < 1f ? rates.vanillaSnow() : 0f)) * dt);
                if (high < cap) high = Math.min(cap, high + (rate + (high < 1f ? rates.vanillaSnow() : 0f)) * dt);
            }
            if (rates.melt() > 0f && warmth > meltAbove) {
                float melt = open.layers(warmth, sky[i], raining[i] && warmth >= snowLine) * rates.melt() * dt;
                low = Math.max(0f, low - melt);
                high = Math.max(0f, high - melt);
            }
        }
        return new Spot(low, high);
    }

    private Spot replayIce(TemperatureBlend.Blend blend, int adjust, int kind) {
        float melt = rates.melt() * LakeThaw.pace(ICE_SHORTEST * (float) Math.pow(ICE_LONGEST / ICE_SHORTEST, kind / (ICE_KINDS - 1.0)));
        float base = stillWarmth(blend, adjust);
        float[] offsets = offsets(blend);
        float low = 0f, high = 1f;
        for (int i = 0; i < steps; i++) {
            float warmth = base + offsets[i];
            float change;
            if (warmth < 0f) change = rates.freeze() * SeasonalWorldTicker.freezeSpeed(warmth) * length[i];
            else if (warmth > SeasonalWorldTicker.MELT_THRESHOLD) change = -Math.min(1f, warmth * 4f) * melt * length[i];
            else continue;
            low = Math.max(0f, Math.min(1f, low + change));
            high = Math.max(0f, Math.min(1f, high + change));
        }
        return new Spot(low, high);
    }

    // ---------------------------------------------------------------- has it changed?

    /**
     * The share (0..1) of the columns drawn with this forecast that would look different with a
     * {@code later} one. Checks about {@code limit} of the climates in use.
     */
    public float changedBy(SnowForecast later, int limit) {
        Tally count = new Tally(1);
        visit((blend, adjust, line, spot) -> count.seen++);
        Tally tally = new Tally(Math.max(1, count.seen / Math.max(1, limit)));
        visit((blend, adjust, line, spot) -> {
            if (tally.seen++ % tally.stride != 0) return;
            Spot then = later.spot(blend, adjust, line);
            int uses = Math.max(1, spot.uses);
            tally.columns += uses;
            // How deep the snow is hardly shows from afar; whether there is any does.
            if (Integer.signum(verdict(spot.low, spot.high)) != Integer.signum(verdict(then.low, then.high))) tally.changed += uses;
        });
        return tally.columns == 0 ? 0f : tally.changed / (float) tally.columns;
    }

    private static final class Tally {
        final int stride;
        int seen;
        long columns, changed;

        Tally(int stride) {
            this.stride = stride;
        }
    }

    private interface Visitor {
        void visit(TemperatureBlend.Blend blend, int adjust, int line, Spot spot);
    }

    private void visit(Visitor visitor) {
        climates.forEach((blend, climate) -> {
            for (int a = 0; a < ADJUST_BUCKETS; a++) {
                Spot[] kinds = climate.ice[a];
                if (kinds != null) for (int k = 0; k < ICE_KINDS; k++) if (kinds[k] != null) visitor.visit(blend, a, -1 - k, kinds[k]);
                Spot[] lines = climate.snow[a];
                if (lines == null) continue;
                for (int l = 0; l < LINES; l++) if (lines[l] != null) visitor.visit(blend, a, l, lines[l]);
            }
        });
    }
}
