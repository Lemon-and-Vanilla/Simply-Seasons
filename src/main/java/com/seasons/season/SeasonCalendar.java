package com.seasons.season;

/**
 * The shared, side-agnostic heart of the mod: turns world time into a year position and
 * a smooth seasonal temperature offset.
 *
 * <p>The temperature is set by day and night targets for each season (in °F, for plains). Each
 * season hits its targets at its midpoint, and a smooth curve runs between them, so every block
 * warms and cools <em>gradually</em> day by day rather than flipping when the season name
 * changes. Cooler biomes keep their usual difference from plains. Hot biomes (deserts, savannas,
 * badlands, and jungles nearly) follow their own, gentler targets ({@link #climateBase},
 * {@link #seasonalSensitivity}), so a savanna winter is mild rather than blistering. Vanilla systems that read biome temperature
 * (snowfall, rain vs. snow, water freezing, snow golems, worldgen snow) follow along
 * automatically through {@code BiomeMixin}.
 *
 * <p>Values here are mirrored on the client via {@code SeasonSyncPayload}. In single-player the
 * integrated server and the client share this class; both compute identical values from the
 * same world time, so the shared statics agree.
 */
public final class SeasonCalendar {
    public static final long TICKS_PER_DAY = 24000L;
    /** Vanilla's snow/ice threshold in biome temperature units. */
    public static final float FREEZING = 0.15f;

    // Synced settings (server config -> client)
    private static volatile int daysPerSeason = 8;
    /** Plains: the biome the seasonal targets describe. Other biomes shift from it by their own base temperature. */
    public static final float REFERENCE_BASE = 0.8f;
    /** Day and night targets in °F: spring, summer, autumn, winter. */
    private static volatile float[] targetsF = {75f, 55f, 90f, 75f, 75f, 55f, 30f, 15f};
    /** Per season (spring, summer, autumn, winter), at mid-season, in biome temperature units for plains. */
    private static volatile float[] means = new float[4];
    private static volatile float[] swings = new float[4];
    /** Base temperature from which a biome counts as fully hot; plains (0.8) up to here ramps in. */
    private static volatile float tropicalThreshold = 1.0f;
    /** Day °F at mid-winter and mid-summer in the hottest biomes. */
    private static volatile float hotWinterDayF = 55f, hotSummerDayF = 100f;
    /** For a fully hot biome: how much warmer than plains its base is, and how strongly it feels seasons. */
    private static volatile float hotShift = 0.34f, hotStrength = 0.75f;
    /** Ticks added to world time before computing the date; changed by /season set. */
    private static volatile long timeOffset = 0L;
    /** Length of a year in ticks. */
    private static volatile double yearTicks = 8 * 4.0 * TICKS_PER_DAY;

    // Cached per tick
    private static volatile double yearProgress = 0.0;
    private static volatile float seasonalOffset = 0.0f;
    private static volatile float dailyOffset = 0.0f;
    private static volatile boolean active = false;
    /** World clock time plus the calendar offset: the date and time of day the calendar shows. */
    private static volatile long calendarTime = 0L;
    /**
     * Counts every change to the current temperatures (each new tick, new settings), and every
     * change to the settings alone. Lets callers keep a worked-out value until it goes stale.
     */
    private static volatile int epoch = 0, settingsEpoch = 0;
    /** Set when the settings changed, so the next {@link #update} works everything out again. */
    private static volatile boolean settingsChanged = false;

    static {
        setTargets(targetsF);
    }

    private SeasonCalendar() {}

    /**
     * @param targetsFahrenheit day and night °F for spring, summer, autumn and winter, in that
     *                          order (8 values), as felt in plains at the middle of each season
     */
    public static void configure(int days, float[] targetsFahrenheit, float hotWinterDay, float hotSummerDay,
                                 float tropical, long offset) {
        daysPerSeason = Math.max(1, days);
        yearTicks = daysPerSeason * 4.0 * TICKS_PER_DAY;
        tropicalThreshold = tropical;
        hotWinterDayF = hotWinterDay;
        hotSummerDayF = hotSummerDay;
        setTargets(targetsFahrenheit);
        timeOffset = offset;
        settingsChanged = true;
        settingsEpoch++;
        epoch++;
    }

    /** Changes whenever {@link #offsetFor} may give a different answer than before. Never negative. */
    public static int epoch() {
        return epoch & Integer.MAX_VALUE;
    }

    /** Changes whenever the settings do ({@link #climateBase} and the like). Never negative. */
    public static int settingsEpoch() {
        return settingsEpoch & Integer.MAX_VALUE;
    }

    /**
     * Works out how a fully hot biome differs from plains from its mid-winter and mid-summer day
     * targets: a warmer base ({@code hotShift}) and a weaker seasonal swing ({@code hotStrength}).
     * Hot day = plains base + shift + strength x plains' seasonal mean + plains' day/night swing.
     */
    private static void computeHot() {
        float winter = fromFahrenheit(hotWinterDayF) - REFERENCE_BASE - swings[3];
        float summer = fromFahrenheit(hotSummerDayF) - REFERENCE_BASE - swings[1];
        float span = means[1] - means[3];
        float strength = span > 0.01f ? (summer - winter) / span : 1f;
        strength = Math.max(0f, Math.min(1.5f, strength));
        hotStrength = strength;
        hotShift = winter - strength * means[3];
    }

    /** 0 for plains and cooler, 1 for biomes at or above the tropical threshold, a ramp in between. */
    public static float hotness(float baseTemperature) {
        if (baseTemperature <= REFERENCE_BASE) return 0f;
        float span = tropicalThreshold - REFERENCE_BASE;
        if (span <= 0f) return 1f;
        return Math.min(1f, (baseTemperature - REFERENCE_BASE) / span);
    }

    /**
     * The base temperature the seasons are added to. Vanilla's hot biomes sit at 2.0 (over 110°F
     * before any season), far hotter than the targets, so for them it's plains plus a hot shift.
     */
    public static float climateBase(float baseTemperature) {
        float h = hotness(baseTemperature);
        return h <= 0f ? baseTemperature : REFERENCE_BASE + h * hotShift;
    }

    public static float hotWinterDayFahrenheit() {
        return hotWinterDayF;
    }

    public static float hotSummerDayFahrenheit() {
        return hotSummerDayF;
    }

    private static void setTargets(float[] f) {
        float[] m = new float[4], w = new float[4];
        for (int i = 0; i < 4; i++) {
            float day = fromFahrenheit(f[2 * i]), night = fromFahrenheit(f[2 * i + 1]);
            m[i] = (day + night) / 2f - REFERENCE_BASE;
            w[i] = Math.abs(day - night) / 2f;
        }
        targetsF = f.clone();
        means = m;
        swings = w;
        computeHot();
    }

    /** °F to vanilla biome temperature units (0.15 is freezing, 25°C per unit). */
    public static float fromFahrenheit(float f) {
        return (f - 32f) * 5f / 9f / 25f + FREEZING;
    }

    /** Called every tick (server overworld tick and client tick) with the world's time of day. */
    public static void update(long timeOfDay) {
        long t = timeOfDay + timeOffset;
        // Nothing to do if the clock hasn't moved (in single-player the client and the
        // integrated server both call this, usually with the same time).
        if (active && !settingsChanged && t == calendarTime) return;
        settingsChanged = false;
        calendarTime = t;
        yearProgress = progressAt(t);
        seasonalOffset = computeSeasonalOffset(yearProgress);
        dailyOffset = dailyOffsetAt(t, yearProgress);
        active = true;
        epoch++;
    }

    public static void deactivate() {
        active = false;
        seasonalOffset = 0f;
        dailyOffset = 0f;
        epoch++;
    }

    /** Year progress (0..1, spring first) at a calendar time. */
    public static double progressAt(long calendarTicks) {
        return Season.wrap(calendarTicks / yearTicks);
    }

    /** Plains' average temperature at this point in the year, as an offset from its base. */
    public static float computeSeasonalOffset(double progress) {
        return interpolate(means, progress);
    }

    /** Half the gap between the afternoon high and the night-time low at this point in the year. */
    public static float dailySwing(double progress) {
        return interpolate(swings, progress);
    }

    /**
     * Daily cycle: warmest early afternoon (tick ~8000), coldest in the small hours (~20000), by
     * the day/night swing for this time of year.
     */
    public static float dailyOffsetAt(long calendarTicks, double progress) {
        double dayFrac = Math.floorMod(calendarTicks, TICKS_PER_DAY) / (double) TICKS_PER_DAY;
        return (float) (Math.cos(2 * Math.PI * (dayFrac - 0.333)) * dailySwing(progress));
    }

    /** A value that drifts smoothly through the year between four given ones, each reached at mid-season (spring first). */
    public static float throughTheYear(float[] perSeason, double progress) {
        return interpolate(perSeason, progress);
    }

    /**
     * A smooth year-round curve through one value per season, each reached at mid-season
     * (spring 0.125, summer 0.375, autumn 0.625, winter 0.875). Catmull-Rom between neighbours,
     * kept within the two seasons it's between so it never overshoots a target.
     */
    private static float interpolate(float[] perSeason, double progress) {
        double x = Season.wrap(progress - 0.125) * 4.0;
        int k = (int) Math.floor(x) % 4;
        float t = (float) (x - Math.floor(x));
        float p0 = perSeason[(k + 3) % 4], p1 = perSeason[k], p2 = perSeason[(k + 1) % 4], p3 = perSeason[(k + 2) % 4];
        float m1 = (p2 - p0) / 2f, m2 = (p3 - p1) / 2f;
        float t2 = t * t, t3 = t2 * t;
        float v = (2 * t3 - 3 * t2 + 1) * p1 + (t3 - 2 * t2 + t) * m1 + (-2 * t3 + 3 * t2) * p2 + (t3 - t2) * m2;
        return Math.max(Math.min(p1, p2), Math.min(Math.max(p1, p2), v));
    }

    /**
     * How strongly a biome with this base temperature feels seasons. Plains and cooler biomes feel
     * them fully; hot biomes less, as set by their summer and winter targets.
     */
    public static float seasonalSensitivity(float baseTemperature) {
        return 1f + hotness(baseTemperature) * (hotStrength - 1f);
    }

    /** Temperature offset to add to a biome with the given base temperature right now. */
    public static float offsetFor(float baseTemperature) {
        if (!active) return 0f;
        float offset = seasonalOffset * seasonalSensitivity(baseTemperature) + dailyOffset;
        return offset + snowyBiomeCorrection(baseTemperature, offset, yearProgress);
    }

    /**
     * The offset a biome had (or will have) at another time, from the same formula as
     * {@link #offsetFor}, given the parts that are the same for every biome: plains' seasonal offset
     * ({@link #computeSeasonalOffset}) and the daily offset ({@link #dailyOffsetAt}) at year
     * progress {@code progress}. A replay of the weather for chunks that weren't loaded works
     * those out once per step and reuses them for each biome.
     */
    public static float offsetFrom(float baseTemperature, float seasonal, float daily, double progress) {
        float offset = seasonal * seasonalSensitivity(baseTemperature) + daily;
        return offset + snowyBiomeCorrection(baseTemperature, offset, progress);
    }

    /**
     * Naturally snowy biomes (base temperature below freezing: snowy plains, snowy taiga, groves,
     * frozen peaks...) stay below freezing all year except summer. In summer they thaw on a
     * gentle curve that peaks mid-season, so their snow melts and comes back in autumn.
     * Applied before height falloff, so high peaks can still stay frozen.
     */
    public static float snowyBiomeCorrection(float baseTemperature, float offset) {
        return active ? snowyBiomeCorrection(baseTemperature, offset, yearProgress) : 0f;
    }

    private static float snowyBiomeCorrection(float baseTemperature, float offset, double progress) {
        if (baseTemperature >= FREEZING) return 0f;
        float t = baseTemperature + offset;
        if (progress >= 0.25 && progress < 0.5) { // summer
            double seasonProgress = progress * 4.0 - 1.0;
            float target = FREEZING + 0.03f + 0.25f * (float) Math.sin(Math.PI * seasonProgress);
            return t < target ? target - t : 0f;
        }
        float ceiling = FREEZING - 0.03f;
        return t > ceiling ? ceiling - t : 0f;
    }

    /** 0..1 progress through the current season. */
    public static double seasonProgress() {
        return (yearProgress * 4.0) % 1.0;
    }

    public static boolean isActive() {
        return active;
    }

    public static double yearProgress() {
        return yearProgress;
    }

    public static Season season() {
        return Season.fromProgress(yearProgress);
    }

    /** 1-based day within the current season. */
    public static int dayOfSeason() {
        double seasonProgress = (yearProgress * 4.0) % 1.0;
        return (int) Math.floor(seasonProgress * daysPerSeason) + 1;
    }

    public static int daysPerSeason() {
        return daysPerSeason;
    }

    /** Length of a year in ticks. */
    public static long yearTicks() {
        return (long) daysPerSeason * 4L * TICKS_PER_DAY;
    }

    /** Day and night °F targets for spring, summer, autumn and winter (a copy). */
    public static float[] targetsFahrenheit() {
        return targetsF.clone();
    }

    public static float tropicalThreshold() {
        return tropicalThreshold;
    }

    /** Current calendar time (world clock + offset), as of the last {@link #update}. */
    public static long calendarTime() {
        return calendarTime;
    }

    public static long timeOffset() {
        return timeOffset;
    }

    public static float seasonalOffset() {
        return seasonalOffset;
    }

    public static float dailyOffset() {
        return dailyOffset;
    }

    /** Converts vanilla biome temperature to an approximate °C reading for display and player effects. */
    public static float toCelsius(float temperature) {
        return (temperature - FREEZING) * 25f;
    }

    /** Ticks offset needed so that the current time lands at the start of {@code season}. */
    public static long offsetForSeasonStart(long timeOfDay, Season season) {
        long yearTicks = yearTicks();
        long target = (long) (season.startProgress() * yearTicks);
        // Keep the time-of-day phase intact so we only move whole days.
        long dayStartOfNow = Math.floorDiv(timeOfDay, TICKS_PER_DAY) * TICKS_PER_DAY;
        long offset = target - dayStartOfNow;
        return Math.floorMod(offset, yearTicks);
    }
}
