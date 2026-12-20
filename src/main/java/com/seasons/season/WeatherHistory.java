package com.seasons.season;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.seasons.Legacy;
import com.seasons.SeasonsMod;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.List;

/**
 * A short log of the world's weather and calendar, saved with the world, so chunks that weren't
 * loaded can be caught up by replaying what actually happened while they were away.
 *
 * <p>Vanilla weather is world-wide, so the log doesn't need to know where it rained: each chunk
 * works out its own temperature at every moment from the calendar. The log is a list of
 * segments, each starting when the weather changes or the calendar jumps (sleeping,
 * {@code /time set}, {@code /season set}) or changes speed (sunrise and sunset, see
 * {@link DayLength}). Within a segment the calendar runs at a steady rate (1 tick per tick at
 * Minecraft's own speed, 0 with the daylight cycle off), so any moment's date can be worked out
 * from the segment start. About a year of history is kept.
 */
public class WeatherHistory extends SavedData {
    /**
     * Game time = the world's tick counter, which only ever goes up. {@code thundering} marks a
     * thunderstorm, which is a blizzard wherever it's cold enough to snow.
     */
    public record Segment(long start, long calendar, float rate, boolean raining, boolean thundering) {
        // Up to 1.0.29 the rate was saved as a whole number, which reads fine as a float.
        public static final Codec<Segment> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.LONG.fieldOf("start").forGetter(Segment::start),
                Codec.LONG.fieldOf("calendar").forGetter(Segment::calendar),
                Codec.FLOAT.fieldOf("rate").forGetter(Segment::rate),
                Codec.BOOL.fieldOf("raining").forGetter(Segment::raining),
                Codec.BOOL.optionalFieldOf("thundering", false).forGetter(Segment::thundering)
        ).apply(i, Segment::new));

        /** Calendar time at the given game time inside this segment. */
        public long calendarAt(long gameTime) {
            return calendar + (long) Math.floor((gameTime - start) * (double) rate);
        }
    }

    /** A slice of history to replay: {@code length} ticks around calendar time {@code calendar}. */
    public record Step(long length, long calendar, boolean raining, boolean thundering) {}

    private final List<Segment> segments;
    /** Game time when logging began. Chunks saved before then (older mod versions) replay from here. */
    private long since;

    /** Goes up whenever a segment is added or dropped, so replays can tell their steps are still right. Not saved. */
    private int version;

    public WeatherHistory() {
        this(List.of(), Long.MIN_VALUE);
    }

    private WeatherHistory(List<Segment> segments, long since) {
        this.segments = new ArrayList<>(segments);
        this.since = since;
    }

    public boolean isEmpty() {
        return segments.isEmpty();
    }

    /** Changes whenever the segments do. While it stays the same, only the newest segment grows. */
    public int version() {
        return version;
    }

    public long since() {
        return since;
    }

    /** Start of the oldest history still kept. */
    public long earliest() {
        return segments.isEmpty() ? since : segments.getFirst().start();
    }

    /**
     * Called once per overworld tick. Starts a new segment when the weather or the calendar's speed
     * changes, or the calendar doesn't land where the current segment says it should.
     *
     * @param rate how far the calendar moves from this tick to the next
     */
    public void record(long gameTime, long calendar, float rate, boolean raining, boolean thundering, long keepTicks) {
        thundering &= raining;
        if (since == Long.MIN_VALUE) {
            since = gameTime;
            setDirty();
        }
        Segment last = segments.isEmpty() ? null : segments.getLast();
        // At speeds like 0.8 the clock keeps a fraction of a tick we don't see, so it can be one out.
        long slack = rate == Math.rint(rate) ? 0 : 1;
        if (last != null && last.raining() == raining && last.thundering() == thundering && last.rate() == rate
                && Math.abs(last.calendarAt(gameTime) - calendar) <= slack) return;

        if (last != null && last.start() == gameTime) segments.removeLast();
        segments.add(new Segment(gameTime, calendar, rate, raining, thundering));
        prune(gameTime - keepTicks);
        version++;
        setDirty();
    }

    /**
     * Adds a stretch of past snowfall in front of the log. Used once, to carry over the simple
     * snowfall counter older versions of the mod kept.
     */
    public void seedPastStorm(long gameTime, long calendar, long ticks) {
        if (ticks <= 0) return;
        segments.addFirst(new Segment(gameTime - ticks, calendar - ticks, 1f, true, false));
        version++;
        setDirty();
    }

    private void prune(long cutoff) {
        while (segments.size() > 1 && segments.get(1).start() <= cutoff) segments.removeFirst();
    }

    /**
     * History between two game times, cut into steps of at most {@code maxStep} ticks. Stretches
     * where the calendar stood still come back as a single step.
     */
    public List<Step> steps(long from, long to, long maxStep) {
        return steps(segments, from, to, maxStep);
    }

    /** The segments that cover {@code from} onwards. */
    public List<Segment> segmentsFrom(long from) {
        int first = 0;
        while (first + 1 < segments.size() && segments.get(first + 1).start() <= from) first++;
        return List.copyOf(segments.subList(first, segments.size()));
    }

    /** As {@link #steps(long, long, long)}, for segments taken from a log elsewhere (sent to a client). */
    public static List<Step> steps(List<Segment> segments, long from, long to, long maxStep) {
        List<Step> steps = new ArrayList<>();
        for (int i = 0; i < segments.size(); i++) {
            Segment seg = segments.get(i);
            long segEnd = i + 1 < segments.size() ? segments.get(i + 1).start() : to;
            long s = Math.max(from, seg.start());
            long e = Math.min(to, segEnd);
            if (e <= s) continue;
            if (seg.rate() == 0) {
                steps.add(new Step(e - s, seg.calendar(), seg.raining(), seg.thundering()));
                continue;
            }
            for (long t = s; t < e; t += maxStep) {
                long len = Math.min(maxStep, e - t);
                steps.add(new Step(len, seg.calendarAt(t + len / 2), seg.raining(), seg.thundering()));
            }
        }
        return steps;
    }

    private static final Codec<WeatherHistory> CODEC = RecordCodecBuilder.create(i -> i.group(
            Segment.CODEC.listOf().optionalFieldOf("segments", List.of()).forGetter(h -> h.segments),
            Codec.LONG.optionalFieldOf("since", Long.MIN_VALUE).forGetter(WeatherHistory::since)
    ).apply(i, WeatherHistory::new));

    private static final SavedDataType<WeatherHistory> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "weather_history"), WeatherHistory::new, CODEC, null);

    public static WeatherHistory get(MinecraftServer server) {
        return Legacy.savedData(server.getDataStorage(), TYPE, CODEC);
    }
}
