package com.seasons.world;

import com.mojang.serialization.Codec;
import com.seasons.SeasonsMod;
import com.seasons.config.SeasonsConfig;
import com.seasons.season.DayLength;
import com.seasons.season.SeasonCalendar;
import com.seasons.season.SeasonState;
import com.seasons.season.WeatherHistory;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Brings chunks up to date when they load, by replaying the weather they missed.
 *
 * <p>Unloaded chunks don't tick, so without this a chunk left in winter would still be snowy when
 * you come back in summer, and a chunk generated in winter would get vanilla's worldgen snow
 * whether or not it has actually snowed. Either way you'd get a hard snow line along chunk borders.
 *
 * <p>Each chunk remembers the last time it was up to date (its <em>stamp</em>). When it loads, every
 * column replays the {@link WeatherHistory} since then: its temperature at each moment comes from
 * the calendar, storms add snow only where it was cold enough at the time, and warm spells melt
 * it at the same rates live melting uses (faster in the open, slower in shade). Ice forms the same
 * way, and thaws from the shallows toward deep water ({@link LakeThaw}). Brand-new chunks replay from the start of the history (up to a year back),
 * so they end up with the snow that spot would have had if it had always been loaded. Either way
 * at most the last {@link SeasonsConfig#catchUpMaxDays} days are replayed: a few storms fill a
 * spot and a thaw clears it, so older weather hardly matters, and long seasons would make it slow.
 *
 * <p>Live chunks are already up to date, so the stamp is refreshed whenever a chunk stops ticking,
 * every few minutes while it ticks, and when the server stops. "Ticking" means the game actually
 * random-ticks the chunk this tick, which only happens within the simulation distance. Chunks
 * between the simulation and render distances report a ticking status but are never ticked, so
 * they count as not live, and are caught up when they come within the simulation distance. Loads are queued and handled
 * nearest-player-first within a few milliseconds per tick (fewer when the tick is already long), so the chunks you're looking at update
 * almost at once and flying fast doesn't cause lag spikes. A chunk waits until its neighbours are
 * loaded too, because catching it up reads and updates blocks across its edges; doing that early
 * would force the neighbours to load, which would queue them, and so on outwards. The client
 * doesn't draw the outermost ring of chunks it's sent, so nothing visible waits on this.
 */
public final class SnowCatchUp {
    /** Always handle at least this many chunks per tick, even on a slow server. */
    private static final int MIN_CHUNKS_PER_TICK = 2;
    /**
     * Catching up stops once the tick has run this long (a tick should stay under 50 ms), apart
     * from {@link #MIN_MILLIS}. Land loads in bursts, so the ticks with the most to catch up are
     * often the ones already busy with loading it, and the next few usually have room to spare.
     */
    private static final double BUSY_TICK_MILLIS = 30;
    /** Time allowed even in a busy tick, so catching up never stalls. */
    private static final double MIN_MILLIS = 1.5;
    /**
     * How much more is allowed for every tick in a row that ran out of time. A burst is over in a
     * few ticks; on a server whose ticks are always long this keeps new land from piling up.
     */
    private static final double MORE_PER_TICK_BEHIND = 0.25;
    /** Replay resolution: 1/24 of a day, fine enough to follow the daily temperature swing. */
    private static final long STEP_TICKS = 1000L;
    /** How often ticking chunks get their stamp refreshed (matches the autosave interval). */
    private static final long STAMP_INTERVAL = 6000L;
    /** Stamp for a chunk that was just generated and still has its worldgen snow. */
    private static final long FRESH = Long.MIN_VALUE;
    /** Vanilla's own chance per chunk tick to snow on / freeze a random column (3 random ticks x 1/48). */
    private static final float VANILLA_PRECIP_CHANCE = 1f / 16f;
    private static final float COLUMNS = 256f;

    /** Game time this chunk's snow was last brought up to date. */
    public static final AttachmentType<Long> STAMP = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "snow_stamp"), b -> b.persistent(Codec.LONG));

    /** Chunks waiting for catch-up in one dimension. */
    private static final class Backlog {
        final Set<Long> chunks = new LinkedHashSet<>();
        /**
         * Whether a waiting chunk may have become ready: a chunk has loaded since the last look,
         * or the last look ran out of time. The outer ring of loaded chunks waits for neighbours
         * that may never load, and there's no point checking it again every tick.
         */
        boolean worthALook = true;
        long lastLook;
        /** How many ticks in a row ran out of time with chunks still waiting. */
        int ticksBehind;
    }

    /** Even with nothing new loaded, look through the backlog this often, to be safe. */
    private static final long LOOK_INTERVAL = 20L;
    /** How long a replay timeline is reused for chunks that missed the same stretch of weather. */
    private static final long TIMELINE_TICKS = 20L;
    private static final int MAX_TIMELINES = 16;

    private static final Map<ResourceKey<Level>, Backlog> QUEUED = new HashMap<>();
    /** Timelines built in the last second, per dimension, by the time they start from. */
    private static final Map<ResourceKey<Level>, Map<Long, Timeline>> TIMELINES = new HashMap<>();
    /** Chunks kept up to date by live simulation, per dimension. */
    private static final Map<ResourceKey<Level>, Live> LIVE = new HashMap<>();

    /**
     * The chunks the game random-ticked in the last tick, and those it has ticked so far in this
     * one. Comparing them at the end of each tick shows which chunks started or stopped ticking.
     */
    private static final class Live {
        LongOpenHashSet ticking = new LongOpenHashSet();
        LongOpenHashSet now = new LongOpenHashSet();
    }

    /** The level last seen by {@link #onTicked}, to skip the map lookup for every chunk. */
    private static ServerLevel lastLevel;
    private static Live lastLive;

    /** Time spent catching chunks up, and how many, since the server started (for the benchmark). */
    public static volatile long replayNanos;
    public static volatile int replayChunks;

    /** When the current server tick began. */
    private static long tickStarted;

    private SnowCatchUp() {}

    /** Forces class loading so the attachment type is registered during mod init. */
    public static void init() {}

    // ---------------------------------------------------------------- chunk lifecycle

    public static void onChunkLoad(ServerLevel level, LevelChunk chunk, boolean generated) {
        if (!Temperature.hasSeasons(level)) return;
        if (generated) chunk.setAttached(STAMP, FRESH);
        queue(level, chunk);
    }

    /**
     * Called for every chunk the game random-ticks. A chunk that wasn't ticked last tick may have
     * missed weather since its stamp, so it's caught up.
     */
    public static void onTicked(ServerLevel level, LevelChunk chunk) {
        Live live = lastLive;
        if (level != lastLevel) {
            if (!Temperature.hasSeasons(level)) return;
            live = LIVE.computeIfAbsent(level.dimension(), k -> new Live());
            lastLevel = level;
            lastLive = live;
        }
        long key = chunk.getPos().pack();
        if (live.now.add(key) && !live.ticking.contains(key)) queue(level, chunk);
    }

    /** End of a level tick: chunks ticked last tick but not this one have stopped, and are up to date. */
    private static void settleTicking(ServerLevel level) {
        Live live = LIVE.get(level.dimension());
        if (live == null) return;
        LongIterator it = live.ticking.iterator();
        while (it.hasNext()) {
            long key = it.nextLong();
            if (live.now.contains(key)) continue;
            LevelChunk chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
            if (chunk != null) stampIfLive(level, chunk);
        }
        LongOpenHashSet was = live.ticking;
        live.ticking = live.now;
        was.clear();
        live.now = was;
    }

    public static void onChunkUnload(ServerLevel level, LevelChunk chunk) {
        Live live = LIVE.get(level.dimension());
        if (live != null) {
            long key = chunk.getPos().pack();
            boolean ticking = live.ticking.remove(key);
            if (live.now.remove(key) || ticking) stampIfLive(level, chunk);
        }
        // Still-waiting chunks keep their old stamp and are caught up next time they load.
        Set<Long> queued = queued(level);
        if (queued != null) queued.remove(chunk.getPos().pack());
    }

    /** Marks every ticking chunk as up to date; called before the world saves on shutdown. */
    public static void stampAllTicking(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            Live live = LIVE.get(level.dimension());
            if (live != null) stampAll(level, live.ticking);
        }
    }

    private static void stampAll(ServerLevel level, LongOpenHashSet keys) {
        LongIterator it = keys.iterator();
        while (it.hasNext()) {
            long key = it.nextLong();
            LevelChunk chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
            if (chunk != null) stampIfLive(level, chunk);
        }
    }

    public static void clear() {
        QUEUED.clear();
        LIVE.clear();
        TIMELINES.clear();
        lastLevel = null;
        lastLive = null;
    }

    /** The chunks waiting for catch-up in this dimension, or null if there have never been any. */
    private static Set<Long> queued(ServerLevel level) {
        Backlog backlog = QUEUED.get(level.dimension());
        return backlog == null ? null : backlog.chunks;
    }

    private static void queue(ServerLevel level, LevelChunk chunk) {
        Backlog backlog = QUEUED.computeIfAbsent(level.dimension(), k -> new Backlog());
        backlog.chunks.add(chunk.getPos().pack());
        // This chunk may be ready, and may be the neighbour another one was waiting for.
        backlog.worthALook = true;
    }

    /** Overworld catch-up backlog, for tests and debugging. */
    public static int pendingOverworld(MinecraftServer server) {
        return pending(server.overworld());
    }

    /** How many chunks in this dimension are still waiting for catch-up. */
    public static int pending(ServerLevel level) {
        Set<Long> queued = queued(level);
        return queued == null ? 0 : queued.size();
    }

    /** Waiting chunks that could be caught up right now (neighbours loaded), for tests. */
    public static int pendingReadyOverworld(MinecraftServer server) {
        ServerLevel level = server.overworld();
        Set<Long> queued = queued(level);
        if (queued == null) return 0;
        int n = 0;
        for (long key : queued) if (neighboursLoaded(level, key)) n++;
        return n;
    }

    /** Whether this chunk and all 8 around it are fully loaded, so catching it up loads nothing new. */
    private static boolean neighboursLoaded(ServerLevel level, long key) {
        int cx = ChunkPos.getX(key), cz = ChunkPos.getZ(key);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (level.getChunkSource().getChunkNow(cx + dx, cz + dz) == null) return false;
            }
        }
        return true;
    }

    /** A chunk waiting for catch-up isn't up to date yet, so it keeps its old stamp. */
    private static void stampIfLive(ServerLevel level, LevelChunk chunk) {
        Set<Long> queued = queued(level);
        if (queued != null && queued.contains(chunk.getPos().pack())) return;
        stamp(level, chunk);
    }

    private static void stamp(ServerLevel level, LevelChunk chunk) {
        chunk.setAttached(STAMP, level.getGameTime());
        chunk.markUnsaved();
    }

    // ---------------------------------------------------------------- ticking

    /** Overworld only: logs the weather and calendar for later replay. */
    public static void recordWeather(ServerLevel overworld) {
        MinecraftServer server = overworld.getServer();
        WeatherHistory history = WeatherHistory.get(server);
        if (history.isEmpty()) {
            // First run on this world with weather history: carry over the old snowfall counter.
            history.seedPastStorm(overworld.getGameTime(), SeasonCalendar.calendarTime(),
                    SeasonState.get(server).snowfallTicks());
        }
        history.record(overworld.getGameTime(), SeasonCalendar.calendarTime(), DayLength.clockSpeed(overworld), overworld.isRaining(),
                overworld.isThundering(), keepTicks());
    }

    /** About a year of history: enough for a new chunk to see a full cycle. */
    private static long keepTicks() {
        return (long) SeasonCalendar.daysPerSeason() * 4L * SeasonCalendar.TICKS_PER_DAY + SeasonCalendar.TICKS_PER_DAY;
    }

    /** Called at the start of each server tick. */
    public static void startTick() {
        tickStarted = System.nanoTime();
    }

    /**
     * Milliseconds to spend catching chunks up now: the configured amount, or less if the tick
     * has already taken {@code elapsed} milliseconds and that would make it a long one.
     */
    private static double budget(double configured, double elapsed, int ticksBehind) {
        double least = MIN_MILLIS + MORE_PER_TICK_BEHIND * ticksBehind;
        return Math.min(configured, Math.max(least, BUSY_TICK_MILLIS - elapsed));
    }

    /** Called at the end of each level tick. */
    public static void tick(ServerLevel level) {
        settleTicking(level);
        if (!SeasonCalendar.isActive() || !Temperature.hasSeasons(level)) return;
        WeatherHistory history = WeatherHistory.get(level.getServer());

        if (level.getGameTime() % STAMP_INTERVAL == 0) {
            Live live = LIVE.get(level.dimension());
            if (live != null) stampAll(level, live.ticking);
        }

        Backlog backlog = QUEUED.get(level.dimension());
        if (backlog == null || backlog.chunks.isEmpty()) return;
        long now = level.getGameTime();
        if (!backlog.worthALook && now - backlog.lastLook < LOOK_INTERVAL) return;
        backlog.worthALook = false;
        backlog.lastLook = now;
        Set<Long> queued = backlog.chunks;
        SeasonsConfig cfg = SeasonsConfig.get();
        long started = System.nanoTime();
        double budget = budget(cfg.catchUpMillisPerTick, (started - tickStarted) / 1e6, backlog.ticksBehind);
        long deadline = started + (long) (budget * 1e6);
        // Chunks caught up from the same moment (every new chunk, and chunks that stopped ticking
        // together) share one timeline, which is kept for a second.
        Map<Long, Timeline> timelines = TIMELINES.computeIfAbsent(level.dimension(), k -> new HashMap<>());
        int version = history.version(), settings = SeasonCalendar.settingsEpoch();
        timelines.values().removeIf(t -> !t.stillGood(now, version, settings, cfg));
        int done = 0;
        boolean outOfTime = false;
        for (long key : nearestFirst(level, queued)) {
            if (done >= MIN_CHUNKS_PER_TICK && System.nanoTime() >= deadline) {
                backlog.worthALook = outOfTime = true; // carry on next tick
                break;
            }
            LevelChunk chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
            if (chunk == null) {
                queued.remove(key);
            } else if (neighboursLoaded(level, key)) {
                queued.remove(key);
                long start = System.nanoTime();
                reconcile(level, chunk, history, timelines, cfg);
                replayNanos += System.nanoTime() - start;
                replayChunks++;
                done++;
            }
        }
        backlog.ticksBehind = outOfTime ? backlog.ticksBehind + 1 : 0;
    }

    /**
     * Queued chunks ordered by distance to the nearest player, so what you're looking at updates
     * first and the far edge of your view fills in last. With no players, in arrival order.
     */
    private static long[] nearestFirst(ServerLevel level, Set<Long> queued) {
        long[] keys = new long[queued.size()];
        int n = 0;
        for (long key : queued) keys[n++] = key;
        var players = level.players();
        if (players.isEmpty() || n <= MIN_CHUNKS_PER_TICK) return keys;

        int[] px = new int[players.size()];
        int[] pz = new int[players.size()];
        for (int p = 0; p < px.length; p++) {
            long pos = players.get(p).chunkPosition().pack();
            px[p] = ChunkPos.getX(pos);
            pz[p] = ChunkPos.getZ(pos);
        }
        // Sort by (distance << 32 | index) so one primitive sort orders the keys.
        long[] order = new long[n];
        for (int i = 0; i < n; i++) {
            int x = ChunkPos.getX(keys[i]), z = ChunkPos.getZ(keys[i]);
            long best = Long.MAX_VALUE;
            for (int p = 0; p < px.length; p++) {
                long dx = x - px[p], dz = z - pz[p];
                best = Math.min(best, dx * dx + dz * dz);
            }
            order[i] = (Math.min(best, Integer.MAX_VALUE) << 32) | i;
        }
        Arrays.sort(order);
        long[] sorted = new long[n];
        for (int i = 0; i < n; i++) sorted[i] = keys[(int) order[i]];
        return sorted;
    }

    // ---------------------------------------------------------------- replay

    /**
     * A stretch of weather history laid out for replay, one entry per step. Everything that's the
     * same for every column is worked out here once: the sky, the wind and whether the trees were
     * bare at each step, and each biome temperature's seasonal offset.
     */
    private static final class Timeline {
        final int steps;
        /** Ticks each step lasts. */
        final float[] length;
        final boolean[] raining, blizzard, bare;
        final SeasonalWorldTicker.Sky[] sky;
        /** The direction the wind blew toward, as {@link Direction#get2DDataValue()}. */
        final byte[] wind;
        /** For each step, the first step from there on with rain or snow falling ({@link #steps} if none). */
        final int[] nextStorm;
        // The parts of the seasonal offset that are the same for every biome.
        private final float[] seasonal, daily;
        private final double[] progress;
        private final Map<Float, float[]> offsetsByBase = new HashMap<>();
        // Scratch space for offsets(): the biome base temperatures around one column, and their weights.
        private float[] bases = new float[16], shares = new float[16];
        // When it was built, and from what, to tell when it has gone stale.
        private final long builtAt;
        private final int historyVersion, settingsEpoch;
        private final boolean blizzards, bareTrees;

        Timeline(ServerLevel level, WeatherHistory history, long from, long to, SeasonsConfig cfg) {
            builtAt = to;
            historyVersion = history.version();
            settingsEpoch = SeasonCalendar.settingsEpoch();
            blizzards = cfg.enableBlizzards;
            bareTrees = cfg.bareWinterTrees;
            List<WeatherHistory.Step> list = history.steps(from, to, STEP_TICKS);
            int n = steps = list.size();
            length = new float[n];
            raining = new boolean[n];
            blizzard = new boolean[n];
            bare = new boolean[n];
            sky = new SeasonalWorldTicker.Sky[n];
            wind = new byte[n];
            nextStorm = new int[n + 1];
            seasonal = new float[n];
            daily = new float[n];
            progress = new double[n];
            for (int i = 0; i < n; i++) {
                WeatherHistory.Step step = list.get(i);
                long calendar = step.calendar();
                length[i] = step.length();
                raining[i] = step.raining();
                blizzard[i] = cfg.enableBlizzards && step.thundering();
                bare[i] = Canopy.bare(calendar);
                sky[i] = SeasonalWorldTicker.Sky.at(calendar, step.raining() ? 1f : 0f);
                wind[i] = (byte) Wind.toward(level, calendar).get2DDataValue();
                progress[i] = SeasonCalendar.progressAt(calendar);
                seasonal[i] = SeasonCalendar.computeSeasonalOffset(progress[i]);
                daily[i] = SeasonCalendar.dailyOffsetAt(calendar, progress[i]);
            }
            nextStorm[n] = n;
            for (int i = n - 1; i >= 0; i--) nextStorm[i] = raining[i] ? i : nextStorm[i + 1];
        }

        /**
         * Whether this still describes the weather up to {@code now}: built within the last
         * second from the same history and settings. (A chunk caught up with it misses at most
         * that second, far less than it has already spent waiting in the queue.)
         */
        boolean stillGood(long now, int historyVersion, int settingsEpoch, SeasonsConfig cfg) {
            return now >= builtAt && now - builtAt < TIMELINE_TICKS
                    && historyVersion == this.historyVersion && settingsEpoch == this.settingsEpoch
                    && cfg.enableBlizzards == blizzards && cfg.bareWinterTrees == bareTrees;
        }

        /**
         * The seasonal offset at every step for a column with this blend of biomes around it.
         * Uses {@code scratch} (at least {@link #steps} long) unless only one biome temperature
         * is in reach, which is the usual case away from biome borders.
         */
        float[] offsets(TemperatureBlend.Sample sample, float[] scratch) {
            // The column's temperature is a weighted mix of a few biome base temperatures (four
            // cells, each a blend of the biomes around it); add up each one's share.
            TemperatureBlend.Blend[] cells = sample.cells();
            float[] cellWeights = sample.weights();
            int n = 0;
            for (int c = 0; c < 4; c++) {
                float w = cellWeights[c];
                if (w <= 0f) continue;
                float[] cellBases = cells[c].bases(), cellShares = cells[c].weights();
                for (int j = 0; j < cellBases.length; j++) {
                    float base = cellBases[j];
                    int k = 0;
                    while (k < n && bases[k] != base) k++;
                    if (k == n) {
                        if (n == bases.length) {
                            bases = Arrays.copyOf(bases, n * 2);
                            shares = Arrays.copyOf(shares, n * 2);
                        }
                        bases[n] = base;
                        shares[n++] = 0f;
                    }
                    shares[k] += w * cellShares[j];
                }
            }
            if (n == 1) return forBase(bases[0]);
            Arrays.fill(scratch, 0, steps, 0f);
            for (int k = 0; k < n; k++) {
                float share = shares[k];
                float[] own = forBase(bases[k]);
                for (int i = 0; i < steps; i++) scratch[i] += share * own[i];
            }
            return scratch;
        }

        private float[] forBase(float base) {
            return offsetsByBase.computeIfAbsent(base, b -> {
                float[] o = new float[steps];
                for (int i = 0; i < steps; i++) o[i] = SeasonCalendar.offsetFrom(b, seasonal[i], daily[i], progress[i]);
                return o;
            });
        }
    }

    static void reconcile(ServerLevel level, LevelChunk chunk, WeatherHistory history, Map<Long, Timeline> timelines,
                          SeasonsConfig cfg) {
        long now = level.getGameTime();
        Long stamp = chunk.getAttached(STAMP);
        // A new chunk replays everything on record, starting from the snow the world generated.
        long from = stamp == null ? history.since() : stamp == FRESH ? history.earliest() : stamp;
        from = Math.max(from, history.earliest());
        if (cfg.catchUpMaxDays > 0) {
            // Rounded down to a whole day, so chunks caught up around the same time share a timeline.
            long cutoff = now - cfg.catchUpMaxDays * SeasonCalendar.TICKS_PER_DAY;
            from = Math.max(from, cutoff - Math.floorMod(cutoff, SeasonCalendar.TICKS_PER_DAY));
        }
        stamp(level, chunk);
        if (from >= now) return;

        Timeline timeline = timelines.get(from);
        if (timeline == null) {
            if (timelines.size() >= MAX_TIMELINES) timelines.clear();
            timelines.put(from, timeline = new Timeline(level, history, from, now, cfg));
        }
        if (timeline.steps == 0) return;
        float[] scratch = new float[timeline.steps];
        ChunkPos cp = chunk.getPos();
        int minX = cp.getMinBlockX(), minZ = cp.getMinBlockZ();
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                BlockPos top = new BlockPos(minX + dx, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, dx, dz) + 1, minZ + dz);
                Biome biome = level.getBiome(top).value();
                if (!biome.hasPrecipitation()) continue;
                Temperature.Climate climate = Temperature.climate(level, biome, top);
                replayColumn(level, chunk, top, climate.still(), timeline, timeline.offsets(climate.blend(), scratch), cfg);
            }
        }
    }

    private static void replayColumn(ServerLevel level, LevelChunk chunk, BlockPos top, float still,
                                     Timeline timeline, float[] offsets, SeasonsConfig cfg) {
        // Snow and ice the world generated are the starting point: the replay melts them on warm
        // days and adds to them on cold ones. (Throwing them away wherever it's above freezing on
        // average left the warm outer part of snowy biomes bare, cut off along the smooth line
        // where the blended temperature crosses freezing.)
        boolean sky = SeasonalWorldTicker.openToSky(level, chunk, top);
        replaySpot(level, chunk, top, null, sky ? 1f : 0f, false, true, still, timeline, offsets, cfg);
        SnowDrifts.Drift drift = SnowDrifts.find(level, chunk, top, cfg);
        // The ground under a tree canopy: snow falls through bare deciduous trees in winter, and
        // any snow there melts like everywhere else.
        BlockPos ground = SeasonalWorldTicker.groundUnderLeaves(chunk, top);
        boolean underCanopy = ground.getY() < top.getY();
        boolean bareable = underCanopy && cfg.bareWinterTrees && Canopy.groundUnderDeciduous(level, chunk, top) != null;
        if (drift != null) {
            boolean atGround = SeasonalWorldTicker.samePile(level, chunk, drift.pos(), ground);
            replaySpot(level, chunk, drift.pos(), drift, drift.rateFactor(cfg), bareable && atGround, false,
                    still, timeline, offsets, cfg);
            if (atGround) return;
        }
        if (underCanopy) {
            replaySpot(level, chunk, ground, null, 0f, bareable, false, still, timeline, offsets, cfg);
        }
    }

    /**
     * How snow settles on an open surface spot: into a ramp at the foot of a step, or else moved
     * about by the wind, with a snowfall rate and a change to the deepest pile for each direction
     * the wind can blow toward (by {@link Direction#get2DDataValue()}).
     */
    private record Settling(boolean ramp, float[] windRate, int[] windExtra) {
        static final Settling PLAIN = new Settling(false, null, null);
        static final Settling RAMP = new Settling(true, null, null);

        static Settling at(ServerLevel level, LevelChunk chunk, BlockPos air, SeasonsConfig cfg) {
            // At the foot of a step snow drifts deeper, and twice as fast, into a ramp. The step's
            // own snow is assumed to be as deep as the weather allowed.
            if (SeasonalWorldTicker.stepSnow(level, chunk, air, cfg) >= 0) return RAMP;
            // Elsewhere, wind piles snow behind obstacles and strips it off hilltops.
            Wind.Site site = Wind.site(level, chunk, air, cfg);
            if (site == null) return PLAIN;
            float[] rate = new float[4];
            int[] extra = new int[4];
            for (Direction toward : Direction.Plane.HORIZONTAL) {
                Wind.Effect effect = site.effect(toward);
                rate[toward.get2DDataValue()] = effect.rate();
                extra[toward.get2DDataValue()] = effect.extraLayers();
            }
            return new Settling(false, rate, extra);
        }
    }

    /**
     * Replays one spot where snow can land: the open surface ({@code surfaceSpot}), a sheltered
     * spot the wind reaches ({@code drift}), or the ground under a tree canopy. {@code exposure}
     * scales snowfall there; with {@code bareCanopy} snow also falls through bare branches in
     * winter. The surface also gets vanilla's own snowfall, wind drifts, and handles freezing water.
     */
    private static void replaySpot(ServerLevel level, LevelChunk chunk, BlockPos spot, SnowDrifts.Drift drift,
                                   float exposure, boolean bareCanopy, boolean surfaceSpot, float still,
                                   Timeline timeline, float[] offsets, SeasonsConfig cfg) {
        // The lowest snow block, so a ramp stacked past a full block counts as one pile.
        BlockPos snowPos = SeasonalWorldTicker.snowBase(level, chunk, spot);
        int current = snowPos == null ? 0 : SeasonalWorldTicker.depth(level, chunk, snowPos);
        int currentBase = Math.min(8, current);
        BlockPos air = snowPos != null ? snowPos : spot;
        BlockPos surface = air.below();
        BlockState surfaceState = SeasonalWorldTicker.read(level, chunk, surface);
        // Water freezes at the surface, and at the ground under tree leaves (not under roofs).
        boolean waterSpot = (surfaceSpot || openUnderLeaves(level, chunk, air))
                && (surfaceState.is(Blocks.ICE) || !surfaceState.getFluidState().isEmpty());
        boolean isIce = waterSpot && surfaceState.is(Blocks.ICE);
        boolean isWater = waterSpot && !isIce && ((surfaceState.is(Blocks.WATER) && surfaceState.getFluidState().isSource())
                || (cfg.iceCoversShallowSeagrass && SeasonalWorldTicker.isShallowSeagrass(level, chunk, surface, surfaceState)));
        boolean freezes = isIce || isWater;
        boolean canDust = cfg.enableSnowDusting && surfaceState.hasProperty(BlockStateProperties.SNOWY);

        float layers = current;
        float frozen = isIce ? 1f : 0f;
        float thawPace = 0f; // worked out once there's ice to thaw
        // Chance this spot is dusted (dusting is all-or-nothing per block, so track the odds).
        // Snowfall raises the odds and melting lowers them, each by an exponential; runs of one
        // or the other are added up (dustGain, dustLoss) and applied in one go when the other starts.
        float dust = snowPos == null && canDust && surfaceState.getValue(BlockStateProperties.SNOWY) ? 1f : 0f;
        float dustGain = 0f, dustLoss = 0f;

        float speed = SeasonalWorldTicker.speed();
        float snowRate = cfg.snowfallChancePerChunkTick / COLUMNS * speed;
        float dustRate = cfg.snowDustingChancePerChunkTick / COLUMNS * speed;
        float vanillaRate = surfaceSpot ? VANILLA_PRECIP_CHANCE / COLUMNS : 0f;
        float freezeRate = VANILLA_PRECIP_CHANCE / COLUMNS * speed;
        float meltRate = cfg.enableMelting ? cfg.meltChancePerChunkTick / COLUMNS * speed : 0f;
        int usualCap = SeasonalWorldTicker.maxLayers(cfg, false), blizzardCap = SeasonalWorldTicker.maxLayers(cfg, true);
        // Snow in the sun can melt below freezing.
        float meltAbove = SeasonalWorldTicker.MELT_THRESHOLD - SeasonalWorldTicker.MAX_FELT_BONUS;
        // Near freezing some columns get rain and some snow (Temperature.snowLineOffset).
        float snowLine = Temperature.snowLineOffset(spot.getX(), spot.getZ());
        float base = still - Temperature.FREEZING;
        // Ramps and wind only matter on the open surface. Worked out when snow first falls here
        // (many spots never see any), or up front for a ramp that's already deeper than a block.
        boolean settles = surfaceSpot && exposure > 0f;
        Settling settling = settles && current > 8 ? Settling.at(level, chunk, air, cfg) : null;
        // Worked out only if this spot ever has snow to melt: with the trees in leaf, and bare.
        SeasonalWorldTicker.Sun leafySun = null, bareSun = null;
        boolean everSnowedOn = exposure > 0f || bareCanopy;

        float[] length = timeline.length;
        boolean[] storms = timeline.raining, bareTrees = timeline.bare;
        int steps = timeline.steps;
        for (int i = 0; i < steps; i++) {
            // Bare ground, and no water to freeze: nothing happens until the next storm.
            if (layers <= 0f && dust <= 0f && dustGain <= 0f && !freezes) {
                i = timeline.nextStorm[i];
                if (i >= steps) break;
            }
            float warmth = base + offsets[i];
            float dt = length[i];
            boolean raining = storms[i];
            boolean bare = bareTrees[i];

            if (raining && warmth < snowLine) {
                boolean throughBranches = bareCanopy && bare && Canopy.BARE_SNOWFALL > exposure;
                float open = throughBranches ? Canopy.BARE_SNOWFALL : exposure;
                if (open > 0f) {
                    boolean blizzard = timeline.blizzard[i];
                    float rate = blizzard ? cfg.blizzardSnowfallMultiplier : 1f;
                    int cap = blizzard ? blizzardCap : usualCap;
                    if (drift != null && !throughBranches) cap = drift.cap(cap);
                    if (settles) {
                        if (settling == null) settling = Settling.at(level, chunk, air, cfg);
                        if (settling.ramp) {
                            cap = SeasonalWorldTicker.rampLayersFor(cap);
                            rate *= 2f;
                        } else if (settling.windRate != null) {
                            int toward = timeline.wind[i];
                            cap = Math.max(1, Math.min(8, cap + settling.windExtra[toward]));
                            rate *= settling.windRate[toward];
                        }
                    }
                    rate *= SeasonalWorldTicker.snowSpeed(warmth);
                    // Vanilla lays the first layer itself, on top of the mod's own snowfall.
                    float vanilla = layers < 1f ? vanillaRate : 0f;
                    if (layers < cap) layers = Math.min(cap, layers + (snowRate * open * rate + vanilla) * dt);
                    if (canDust) {
                        if (dustLoss > 0f) {
                            dust *= (float) Math.exp(-dustLoss);
                            dustLoss = 0f;
                        }
                        dustGain += dustRate * open * rate * dt;
                    }
                }
            }
            if (meltRate > 0f && warmth > meltAbove && (layers > 0f || dust > 0f || dustGain > 0f)) {
                SeasonalWorldTicker.Sun sun = bare ? bareSun : leafySun;
                if (sun == null) {
                    SeasonalWorldTicker.Shade shade = SeasonalWorldTicker.shade(level, chunk, air);
                    leafySun = shade.sun(false);
                    bareSun = shade.sun(true);
                    sun = bare ? bareSun : leafySun;
                }
                boolean rainedOn = raining && warmth >= snowLine && !sun.roofed();
                float melt = sun.layers(warmth, timeline.sky[i], rainedOn) * meltRate * dt;
                if (melt > 0f) {
                    layers = Math.max(0f, layers - melt);
                    if (dustGain > 0f) {
                        dust = 1f - (1f - dust) * (float) Math.exp(-dustGain);
                        dustGain = 0f;
                    }
                    if (dust > 0f) dustLoss += melt;
                }
            }
            if (freezes) {
                if (warmth < 0f) frozen = Math.min(1f, frozen + freezeRate * SeasonalWorldTicker.freezeSpeed(warmth) * dt);
                else if (frozen > 0f && warmth > SeasonalWorldTicker.MELT_THRESHOLD && layers <= 0f) {
                    if (thawPace == 0f) thawPace = LakeThaw.pace(LakeThaw.melts(waterDepth(level, chunk, surface), surface.getX(), surface.getZ()));
                    frozen = Math.max(0f, frozen - Math.min(1f, warmth * 4f) * thawPace * meltRate * dt);
                }
            }
        }
        if (dustGain > 0f) dust = 1f - (1f - dust) * (float) Math.exp(-dustGain);
        else if (dustLoss > 0f) dust *= (float) Math.exp(-dustLoss);

        boolean ramp = settling != null && settling.ramp;
        int full = Math.max(0, Math.min(ramp ? SeasonalWorldTicker.MAX_RAMP : 8, Math.round(layers)));
        int target = Math.min(8, full);
        // Shrink or clear any snow stacked on top first, so it never sits on less than a full block.
        if (current > 8 && full < current) {
            BlockPos upper = air.above();
            if (full <= 8) level.removeBlock(upper, false);
            else level.setBlockAndUpdate(upper, SeasonalWorldTicker.read(level, chunk, upper).setValue(SnowLayerBlock.LAYERS, full - 8));
        }
        if (target > currentBase) {
            if (everSnowedOn) SeasonalWorldTicker.addSnow(level, chunk, spot, target, target - currentBase, cfg);
        } else if (target < currentBase) {
            if (target == 0) {
                level.removeBlock(snowPos, false);
                SeasonalWorldTicker.regrowIfWarm(level, chunk, snowPos, cfg);
            } else {
                level.setBlockAndUpdate(snowPos, SeasonalWorldTicker.read(level, chunk, snowPos).setValue(SnowLayerBlock.LAYERS, target));
            }
        }

        // A ramp deeper than a block carries on with snow stacked on top of the full block.
        if (full > 8 && SeasonalWorldTicker.read(level, chunk, air).is(Blocks.SNOW)) SeasonalWorldTicker.stackSnow(level, chunk, air, full - 8, full - 8);

        if (canDust && target == 0) {
            // Same odds for every block, so a 40% chance means about 40% of the grass is dusted.
            boolean want = columnFraction(air) < dust;
            boolean have = SeasonalWorldTicker.isDusted(level, chunk, air);
            if (want && !have) SeasonalWorldTicker.dust(level, chunk, air);
            else if (!want && have) SeasonalWorldTicker.undust(level, chunk, air);
        }

        if (isIce && frozen < 0.5f) {
            SeasonalWorldTicker.meltIce(level, chunk, surface);
        } else if (isWater && frozen >= 0.5f) {
            SeasonalWorldTicker.freezeWater(level, chunk, surface);
        }
    }

    /**
     * True if nothing but snow lies between {@code air} and the sky, apart from tree leaves:
     * the ground under a canopy, not under a roof or overhang.
     */
    private static boolean openUnderLeaves(ServerLevel level, LevelChunk chunk, BlockPos air) {
        int ground = SeasonalWorldTicker.groundUnderLeaves(chunk, air).getY();
        if (ground < air.getY() || ground > air.getY() + 2) return false;
        for (BlockPos p = air; p.getY() < ground; p = p.above()) {
            BlockState state = SeasonalWorldTicker.read(level, chunk, p);
            if (!state.is(Blocks.SNOW) && !state.is(Blocks.SNOW_BLOCK)) return false;
        }
        return true;
    }

    /** Blocks of water (or ice) from {@code surface} down, as far as {@link LakeThaw} cares. */
    private static int waterDepth(ServerLevel level, LevelChunk chunk, BlockPos surface) {
        int depth = 1;
        BlockPos.MutableBlockPos pos = surface.mutable();
        while (depth < LakeThaw.MAX_DEPTH && !SeasonalWorldTicker.read(level, chunk, pos.move(Direction.DOWN)).getFluidState().isEmpty()) depth++;
        return depth;
    }

    /** A fixed pseudo-random 0..1 per column. */
    private static float columnFraction(BlockPos pos) {
        long h = pos.getX() * 0x9E3779B97F4A7C15L ^ pos.getZ() * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return (h >>> 40) / (float) (1 << 24);
    }
}
