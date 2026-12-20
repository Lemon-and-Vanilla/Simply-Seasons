package com.seasons.world;

import com.seasons.season.SeasonCalendar;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import net.minecraft.resources.ResourceKey;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Smooths temperature across biome borders. Vanilla gives every biome one flat temperature, so a
 * river running through a desert is as cold as a river in the plains and freezes over in winter,
 * and the snow line follows biome borders exactly. Here every spot's temperature is a weighted
 * average of the biomes around it out to {@link #radius()} blocks (closer biomes count more), so
 * the climate changes gradually as you travel and small odd patches (a sliver of snowy plains
 * beside a river) don't stand out.
 *
 * <p>Biomes are sampled on a grid ({@link #spacing()} blocks apart: 16 for the default 256-block
 * radius, down to 4 for small radii). Each grid cell gets one blend, and the temperature between
 * cell centres is interpolated, so it changes a little with every block. Biomes are read near the
 * top of the world, which gives the surface biome everywhere (caves don't count), so the blend is
 * the same at any height and the client can be sent one blend per cell.
 *
 * <p>The server works blends out (biome lookups never load chunks: unloaded areas are answered
 * from the world generator). The client can't see biomes beyond its loaded chunks, so the server
 * sends it the blends around each player ({@link ClimateSync}).
 *
 * <p>The seasonal offset is worked out per biome and then averaged too, so a hot biome next to a
 * temperate one also blends how strongly each feels the seasons.
 *
 * <p>Vanilla asks a biome for its temperature without saying which world it's in, so the world
 * to sample comes from a per-thread context: the level being ticked on the server thread, the
 * client's level on the client thread. Anywhere else (worldgen threads) there's no context and
 * the plain per-biome temperature is used.
 *
 * <p>Lookups are on the hot path (every rain/snow check, every chunk tick), so they avoid locks
 * and garbage: each blend remembers its seasonal temperature until the calendar moves on, and
 * recently used cells are found without taking the lock.
 */
public final class TemperatureBlend {
    private static final int MAX_CELLS = 200_000;
    private static final int MAX_SAMPLES = 400_000;
    /** Cells entirely inside one biome all share one blend per biome temperature. */
    private static final Map<Float, Blend> SINGLE = new ConcurrentHashMap<>();
    /** Recently used cells are kept in a 64x64 table (by cell position), read without locking. */
    private static final int RECENT_BITS = 6, RECENT_MASK = (1 << RECENT_BITS) - 1;

    private static final ThreadLocal<Level> CONTEXT = new ThreadLocal<>();
    private static final Map<Level, Field> FIELDS = new WeakHashMap<>();
    /** The client's copies of what the server sent, per dimension (a respawn makes a new level object). */
    private static final Map<ResourceKey<Level>, Field> CLIENT_FIELDS = new HashMap<>();
    /** The field used last on each side, so the usual lookup doesn't touch the maps above. */
    private static volatile LastField lastServer, lastClient;

    private record LastField(Level level, Field field) {}

    private static volatile int radius = -1;
    private static volatile int spacing = 16;
    /** Kernel: grid offsets (in cells) and weights. */
    private static volatile int[] kernelX = new int[0], kernelZ = new int[0];
    private static volatile float[] kernelWeight = new float[0];

    static {
        setRadius(256);
    }

    private TemperatureBlend() {}

    /** Biome base temperatures around a spot and how much each counts (weights add up to 1). */
    public static final class Blend {
        /** No value worked out yet: an epoch no calendar ever has. */
        private static final long NEVER = -1L;

        private final float[] bases, weights;
        /** The last answers, each packed with the calendar epoch it's for (epoch << 32 | float bits). */
        private volatile long seasonalMemo = NEVER, meanBaseMemo = NEVER;

        public Blend(float[] bases, float[] weights) {
            this.bases = bases;
            this.weights = weights;
        }

        public float[] bases() {
            return bases;
        }

        public float[] weights() {
            return weights;
        }

        /** Average climate base, i.e. the temperature without the season. */
        public float meanBase() {
            int epoch = SeasonCalendar.settingsEpoch();
            long memo = meanBaseMemo;
            if ((int) (memo >>> 32) == epoch) return Float.intBitsToFloat((int) memo);
            float t = 0f;
            for (int i = 0; i < bases.length; i++) t += weights[i] * SeasonCalendar.climateBase(bases[i]);
            meanBaseMemo = pack(epoch, t);
            return t;
        }

        /** Average of each biome's climate base plus its own seasonal offset right now. */
        public float seasonal() {
            // Read the epoch first: if the calendar moves on while this is worked out, the answer
            // is filed under the old epoch and worked out again next time.
            int epoch = SeasonCalendar.epoch();
            long memo = seasonalMemo;
            if ((int) (memo >>> 32) == epoch) return Float.intBitsToFloat((int) memo);
            float t = 0f;
            for (int i = 0; i < bases.length; i++) {
                t += weights[i] * (SeasonCalendar.climateBase(bases[i]) + SeasonCalendar.offsetFor(bases[i]));
            }
            seasonalMemo = pack(epoch, t);
            return t;
        }

        private static long pack(int epoch, float value) {
            return ((long) epoch << 32) | (Float.floatToRawIntBits(value) & 0xFFFFFFFFL);
        }

        public static Blend single(float base) {
            return SINGLE.computeIfAbsent(base, b -> new Blend(new float[]{b}, new float[]{1f}));
        }
    }

    /** One world's sampled biomes and worked-out blends (or, on the client, the blends it was sent). */
    private static final class Field {
        final int spacing, shift;
        final Long2FloatOpenHashMap samples = new Long2FloatOpenHashMap();
        /** Every blend worked out or received. Guarded by this field's lock. */
        final Long2ObjectOpenHashMap<Blend> cells = new Long2ObjectOpenHashMap<>();
        /**
         * Recently used cells by position. Entries never change once made, so any thread can read
         * one without the lock; they're only written while holding it.
         */
        final Recent[] recent = new Recent[1 << (2 * RECENT_BITS)];

        Field(int spacing) {
            this.spacing = spacing;
            this.shift = Integer.numberOfTrailingZeros(spacing);
            samples.defaultReturnValue(Float.NaN);
        }
    }

    private record Recent(long key, Blend blend) {}

    private static int recentSlot(int cx, int cz) {
        return (cx & RECENT_MASK) | ((cz & RECENT_MASK) << RECENT_BITS);
    }

    /** Packs cell coordinates into one key. */
    public static long key(int cx, int cz) {
        return ((long) cx & 0xFFFFFFFFL) | (((long) cz & 0xFFFFFFFFL) << 32);
    }

    public static int keyX(long key) {
        return (int) key;
    }

    public static int keyZ(long key) {
        return (int) (key >>> 32);
    }

    /** Sets the blend radius in blocks; 0 turns blending off. Clears cached blends. */
    public static synchronized void setRadius(int blocks) {
        blocks = Math.max(0, blocks);
        if (blocks == radius) return;
        // Enough samples across the radius to stay smooth, without thousands per cell.
        int step = 4;
        while (step < 16 && blocks / (step * 2) >= 16) step *= 2;
        int n = blocks / step;
        int[] xs = new int[(2 * n + 1) * (2 * n + 1)];
        int[] zs = new int[xs.length];
        float[] ws = new float[xs.length];
        int k = 0;
        for (int dx = -n; dx <= n; dx++) {
            for (int dz = -n; dz <= n; dz++) {
                float d = (float) Math.sqrt(dx * dx + dz * dz) * step;
                // Cone weighting: the spot itself counts most, fading to nothing at the radius.
                float w = 1f - d / (blocks + step);
                if (w <= 0f) continue;
                xs[k] = dx;
                zs[k] = dz;
                ws[k++] = w;
            }
        }
        kernelX = Arrays.copyOf(xs, k);
        kernelZ = Arrays.copyOf(zs, k);
        kernelWeight = Arrays.copyOf(ws, k);
        spacing = step;
        radius = blocks;
        clearCaches();
    }

    public static int radius() {
        return radius;
    }

    /** Blocks between biome samples, and the size of a blend cell. */
    public static int spacing() {
        return spacing;
    }

    // ------------------------------------------------------------------ context

    /** The world temperature lookups on this thread refer to, or null if unknown. */
    public static Level context() {
        return CONTEXT.get();
    }

    public static void setContext(Level level) {
        if (level == null) CONTEXT.remove();
        else CONTEXT.set(level);
    }

    // ------------------------------------------------------------------ lookups

    /**
     * The blends of the four cells around a spot and how much each counts. Interpolating between
     * the cells' centres makes the temperature change a little with every block instead of
     * jumping at cell edges.
     */
    public record Sample(Blend[] cells, float[] weights) {
        public float meanBase() {
            float t = 0f;
            for (int i = 0; i < 4; i++) if (weights[i] > 0f) t += weights[i] * cells[i].meanBase();
            return t;
        }

        public float seasonal() {
            float t = 0f;
            for (int i = 0; i < 4; i++) if (weights[i] > 0f) t += weights[i] * cells[i].seasonal();
            return t;
        }
    }

    /**
     * Temperature at {@code pos} in {@code level} for a biome whose own (vanilla, height-adjusted)
     * temperature there is {@code vanilla}, with the season and neighbouring biomes blended in.
     * Without a level, or with blending off, it's the biome's own season alone.
     */
    public static float apply(Level level, float vanilla, float ownBase, BlockPos pos) {
        if (level == null || radius == 0) {
            return vanilla - ownBase + SeasonCalendar.climateBase(ownBase) + SeasonCalendar.offsetFor(ownBase);
        }
        // Keep this biome's own height falloff / frozen-ocean noise, swap its base for the blend.
        return vanilla - ownBase + seasonalAt(level, pos);
    }

    /** The blended seasonal temperature at {@code pos}: {@link Sample#seasonal()} without making a sample. */
    public static float seasonalAt(Level level, BlockPos pos) {
        if (radius == 0) return Blend.single(level.getBiome(pos).value().getBaseTemperature()).seasonal();
        Field field = fieldFor(level);
        int shift = field.shift, half = field.spacing >> 1, mask = field.spacing - 1;
        // Cell centres sit at s*n + s/2; find the cells whose centres surround pos.
        int px = pos.getX() - half, pz = pos.getZ() - half;
        int x0 = px >> shift, z0 = pz >> shift;
        Blend a = cell(level, field, x0, z0, pos), b = cell(level, field, x0 + 1, z0, pos);
        Blend c = cell(level, field, x0, z0 + 1, pos), d = cell(level, field, x0 + 1, z0 + 1, pos);
        float sa = a.seasonal();
        if (a == b && a == c && a == d) return sa; // one climate all around
        float tx = (px & mask) / (float) field.spacing, tz = (pz & mask) / (float) field.spacing;
        return (1 - tx) * (1 - tz) * sa + tx * (1 - tz) * b.seasonal() + (1 - tx) * tz * c.seasonal() + tx * tz * d.seasonal();
    }

    /** The four cell blends around {@code pos}, weighted by how close their centres are. */
    public static Sample sampleAt(Level level, BlockPos pos) {
        if (radius == 0) {
            Blend own = Blend.single(level.getBiome(pos).value().getBaseTemperature());
            return new Sample(new Blend[]{own, own, own, own}, new float[]{1f, 0f, 0f, 0f});
        }
        Field field = fieldFor(level);
        int shift = field.shift, half = field.spacing >> 1, mask = field.spacing - 1;
        int px = pos.getX() - half, pz = pos.getZ() - half;
        int x0 = px >> shift, z0 = pz >> shift;
        float tx = (px & mask) / (float) field.spacing, tz = (pz & mask) / (float) field.spacing;
        return new Sample(
                new Blend[]{cell(level, field, x0, z0, pos), cell(level, field, x0 + 1, z0, pos),
                        cell(level, field, x0, z0 + 1, pos), cell(level, field, x0 + 1, z0 + 1, pos)},
                new float[]{(1 - tx) * (1 - tz), tx * (1 - tz), (1 - tx) * tz, tx * tz});
    }

    private static Field fieldFor(Level level) {
        boolean client = level.isClientSide();
        LastField last = client ? lastClient : lastServer;
        if (last != null && last.level == level && last.field.spacing == spacing) return last.field;
        synchronized (FIELDS) {
            Field field = client ? CLIENT_FIELDS.get(level.dimension()) : FIELDS.get(level);
            if (field == null || field.spacing != spacing) {
                field = new Field(spacing);
                if (client) CLIENT_FIELDS.put(level.dimension(), field);
                else FIELDS.put(level, field);
            }
            if (client) lastClient = new LastField(level, field);
            else lastServer = new LastField(level, field);
            return field;
        }
    }

    /** Forgets everything the server sent (client disconnected). */
    public static void clearClient() {
        synchronized (FIELDS) {
            CLIENT_FIELDS.clear();
            lastClient = null;
        }
    }

    private static Blend cell(Level level, Field field, int cx, int cz, BlockPos near) {
        long key = key(cx, cz);
        int slot = recentSlot(cx, cz);
        Recent recent = field.recent[slot];
        if (recent != null && recent.key == key) return recent.blend;
        synchronized (field) {
            Blend cached = field.cells.get(key);
            if (cached != null) {
                field.recent[slot] = new Recent(key, cached);
                return cached;
            }
        }
        if (level.isClientSide()) {
            // Not sent yet (just joined, or right at the edge): this biome alone until it is.
            BlockPos at = near != null ? near : new BlockPos(cx * field.spacing, level.getSeaLevel(), cz * field.spacing);
            return Blend.single(level.getBiome(at).value().getBaseTemperature());
        }
        Blend blend = compute(level, field, cx, cz);
        synchronized (field) {
            if (field.cells.size() > MAX_CELLS) field.cells.clear();
            field.cells.put(key, blend);
            field.recent[slot] = new Recent(key, blend);
        }
        return blend;
    }

    /** The blend for one cell (server side), working it out if needed. */
    public static Blend cellBlend(Level level, int cx, int cz) {
        return cell(level, fieldFor(level), cx, cz, null);
    }

    private static Blend compute(Level level, Field field, int cx, int cz) {
        int[] xs = kernelX, zs = kernelZ;
        float[] ws = kernelWeight;
        float[] bases = new float[8];
        float[] weights = new float[8];
        int distinct = 0;
        float total = 0f;
        for (int i = 0; i < xs.length; i++) {
            float base = sample(level, field, cx + xs[i], cz + zs[i]);
            int j = 0;
            while (j < distinct && bases[j] != base) j++;
            if (j == distinct) {
                if (distinct == bases.length) {
                    bases = Arrays.copyOf(bases, distinct * 2);
                    weights = Arrays.copyOf(weights, distinct * 2);
                }
                bases[distinct++] = base;
            }
            weights[j] += ws[i];
            total += ws[i];
        }
        if (distinct == 1) return Blend.single(bases[0]);
        for (int j = 0; j < distinct; j++) weights[j] /= total;
        return new Blend(Arrays.copyOf(bases, distinct), Arrays.copyOf(weights, distinct));
    }

    /** Surface biome base temperature at a grid point (the centre of cell gx, gz). */
    private static float sample(Level level, Field field, int gx, int gz) {
        long key = key(gx, gz);
        synchronized (field) {
            float cached = field.samples.get(key);
            if (!Float.isNaN(cached)) return cached;
        }
        int s = field.spacing;
        // Up near the build limit every column reports its surface biome, never a cave biome.
        BlockPos at = new BlockPos(gx * s + s / 2, level.getMaxY() - 8, gz * s + s / 2);
        float base = level.getBiome(at).value().getBaseTemperature();
        synchronized (field) {
            if (field.samples.size() > MAX_SAMPLES) field.samples.clear();
            field.samples.put(key, base);
        }
        return base;
    }

    // ------------------------------------------------------------------ client

    /** Stores blends the server sent (client side). {@code reset} drops what was there first. */
    public static void acceptCells(Level level, int cellSpacing, boolean reset, long[] keys, Blend[] blends) {
        if (cellSpacing != spacing) return;
        Field field = fieldFor(level);
        synchronized (field) {
            if (reset) {
                field.cells.clear();
                Arrays.fill(field.recent, null);
            }
            for (int i = 0; i < keys.length; i++) {
                field.cells.put(keys[i], blends[i]);
                // Whatever stood in for this cell until now is out of date.
                field.recent[recentSlot(keyX(keys[i]), keyZ(keys[i]))] = null;
            }
        }
    }

    /** True if this world has the blend for this cell (on the client: it was sent). */
    public static boolean hasCell(Level level, int cx, int cz) {
        Field field = fieldFor(level);
        synchronized (field) {
            return field.cells.containsKey(key(cx, cz));
        }
    }

    /** Drops cached blends, e.g. after biomes were changed by a command. */
    public static void clearCaches() {
        synchronized (FIELDS) {
            FIELDS.clear();
            lastServer = null;
        }
        // That includes what clients were sent (in single-player they share this class): send it again.
        ClimateSync.resetAll();
    }
}
