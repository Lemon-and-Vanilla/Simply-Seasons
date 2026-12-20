package com.seasons.season;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.seasons.Legacy;
import com.seasons.SeasonsMod;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Per-world saved data: the calendar offset set by /season set and /season skip (and, for a new
 * world, the start in mid spring). Also still reads the snowfall counter that versions before
 * 1.0.3 kept, so it can seed {@link WeatherHistory}.
 */
public class SeasonState extends SavedData {
    /** A world younger than this (in game ticks) when the mod first sees it counts as new. */
    private static final long NEW_WORLD_TICKS = 100L;

    private long timeOffset;
    private long snowfallTicks;
    /** Whether the calendar's starting point has been settled for this world. */
    private boolean started;

    public SeasonState() {}

    private SeasonState(long timeOffset, long snowfallTicks, boolean started) {
        this.timeOffset = timeOffset;
        this.snowfallTicks = snowfallTicks;
        this.started = started;
    }

    /**
     * The first time the mod runs on a world: a brand-new world starts in the middle of spring,
     * when the weather is mild and the grass and trees are green, so the world looks the way it
     * was generated instead of starting at the tail end of winter. A world that was already
     * being played keeps its date.
     */
    public void settleStart(long gameTime, int daysPerSeason) {
        if (started) return;
        started = true;
        if (gameTime < NEW_WORLD_TICKS && timeOffset == 0L) {
            // Whole days, so the calendar's time of day still matches the sun.
            timeOffset = (Math.max(1, daysPerSeason) / 2) * SeasonCalendar.TICKS_PER_DAY;
        }
        setDirty();
    }

    public long timeOffset() {
        return timeOffset;
    }

    public void setTimeOffset(long offset) {
        this.timeOffset = offset;
        setDirty();
    }

    /** Ticks of precipitation since the last summer, from versions before 1.0.3. No longer updated. */
    public long snowfallTicks() {
        return snowfallTicks;
    }

    private static final Codec<SeasonState> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.optionalFieldOf("time_offset", 0L).forGetter(SeasonState::timeOffset),
            Codec.LONG.optionalFieldOf("snowfall_ticks", 0L).forGetter(SeasonState::snowfallTicks),
            Codec.BOOL.optionalFieldOf("started", false).forGetter(s -> s.started)
    ).apply(i, SeasonState::new));

    private static final SavedDataType<SeasonState> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "calendar"), SeasonState::new, CODEC, null);

    public static SeasonState get(MinecraftServer server) {
        return Legacy.savedData(server.getDataStorage(), TYPE, CODEC);
    }
}
