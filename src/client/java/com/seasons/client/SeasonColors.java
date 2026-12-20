package com.seasons.client;

import com.seasons.client.compat.SeasonFreeMaps;

import java.util.Arrays;

/**
 * Blends grass and foliage colors with the year: a fresh green in spring, turning leaves in
 * autumn, and a dull, bare palette in winter. The blend factors are smooth bumps over the year,
 * so colors drift a little at each refresh instead of switching all at once.
 */
public final class SeasonColors {
    private static final int SPRING_GREEN = 0x6FD23C;
    private static final int AUTUMN_LEAVES = 0xD2691E;
    private static final int AUTUMN_GRASS = 0xB5A651;
    /** Withered brown for leaves still hanging on through winter. */
    private static final int WINTER_LEAVES = 0x7B5B3A;
    /** Dry, dormant straw color for winter grass. */
    private static final int WINTER_GRASS = 0x9C8A5E;
    /** Pale near-white used to frost leaves that have snow resting on them. */
    public static final int SNOW_FROST = 0xF2F6FA;

    /**
     * How strongly each seasonal color is mixed in at one point of the year. Worked out once per
     * color refresh, since every grass and leaf block in every rebuilt chunk asks.
     */
    private record Mix(double progress, float grassSpring, float grassAutumn, float grassWinter,
                       float leafSpring, float leafAutumn, float leafWinter, float turned, float dying) {
        static Mix at(double p) {
            return new Mix(p,
                    bump(p, 0.10, 0.14) * 0.25f, bump(p, 0.64, 0.16) * 0.40f, bump(p, 0.88, 0.20),
                    bump(p, 0.10, 0.14) * 0.20f, bump(p, 0.62, 0.15) * 0.70f, bump(p, 0.87, 0.18),
                    // Autumn colors: rising to the peak, then held until the leaves are fully brown.
                    p < AUTUMN_PEAK ? bump(p, AUTUMN_PEAK, 0.15) : p <= DEAD_LEAVES ? 1f : 0f,
                    // Dying: all the way to brown at DEAD_LEAVES, back off through the end of winter.
                    bump(p, DEAD_LEAVES, 0.18));
        }
    }

    /** The mix the current chunk meshes are built with, or null with seasonal colors off. Only changes on refresh. */
    private static volatile Mix mix;

    private SeasonColors() {}

    public static void set(double yearProgress, boolean on) {
        mix = on ? Mix.at(yearProgress) : null;
    }

    /** Grass at x,z. In winter it's patchy: see {@link #winterGrass}. */
    public static int tintGrass(int color, double x, double z) {
        Mix m = mix;
        if (m == null || SeasonFreeMaps.neutralColors()) return color;
        color = blend(color, SPRING_GREEN, m.grassSpring);
        color = blend(color, AUTUMN_GRASS, m.grassAutumn);
        // Winter: grass goes dormant and dry, drained of nearly all its green.
        color = desaturate(color, m.grassWinter * 0.6f);
        if (m.grassWinter <= 0f || !patchyGrass) return blend(color, WINTER_GRASS, m.grassWinter * 0.80f);
        GrassPatches patches = GRASS.get();
        if (patches.off) return color;
        return blend(color, patches.at((int) Math.floor(x), (int) Math.floor(z)), m.grassWinter * PATCH_STRENGTH);
    }

    private static final int STRAW_PALE = 0xFFE8A6, STRAW_DARK = 0xCDAE68;
    /** Grass that died off completely, and grass that's still a little alive. */
    private static final int DEAD_GRASS = 0x7E6340, DULL_GREEN = 0x8A8E50;
    /** How much of the biome's own grass color the winter patches replace. */
    private static final float PATCH_STRENGTH = 0.88f;
    private static volatile boolean patchyGrass = true;
    /** Patches are drawn this many times bigger, so the game's biome blending doesn't smear them away. */
    private static volatile float patchScale = 1f;

    /** Follows the settings. The patches keep their place, whatever the season. */
    static void setGrassPatches(boolean on, int biomeBlendRadius) {
        patchyGrass = on;
        patchScale = Math.max(1f, (2 * biomeBlendRadius + 1) / 5f);
    }

    /**
     * The color of dormant winter grass at x,z: mostly straw, paler and darker, with spots that are
     * dead and brown and spots that still have some off-color green in them, a few blocks across.
     * Like the autumn leaves it comes from smooth noise maps, so a patch is always in the same place.
     * Edges and colors are stronger here than they look: the game blends them with the blocks around.
     */
    private static int winterGrass(int x, int z, float scale) {
        // Turned, so the patches don't line up with the block grid.
        float u = (x * 0.883f + z * 0.469f) / scale, v = (z * 0.883f - x * 0.469f) / scale;
        float straw = 0.35f * valueNoise(u / 12f, v / 12f, 0x57A1) + 0.65f * valueNoise(u / 3.5f, v / 3.5f, 0x57A2);
        float dead = 0.4f * valueNoise(u / 14f, v / 14f, 0xDEA1) + 0.6f * valueNoise(u / 4f, v / 4f, 0xDEA2);
        float green = 0.45f * valueNoise(u / 16f, v / 16f, 0x6EE1) + 0.55f * valueNoise(u / 4.5f, v / 4.5f, 0x6EE2);
        int color = blend(STRAW_DARK, STRAW_PALE, ramp(straw, 0.38f, 0.62f));
        color = blend(color, DEAD_GRASS, ramp(dead, 0.54f, 0.62f));
        return blend(color, DULL_GREEN, ramp(green, 0.57f, 0.65f));
    }

    /**
     * {@link #winterGrass} for far terrain, where nothing blends a spot with the blocks around it. It's
     * softer instead, and land drawn in big blocks fades to the average color so it doesn't look speckled.
     */
    public static int farWinterGrass(int color, int x, int z, int width) {
        Mix m = mix;
        if (m == null || m.grassWinter <= 0f || !patchyGrass) return color;
        float plain = width <= 2 ? 0f : width >= 32 ? 1f : width == 4 ? 0.15f : width == 8 ? 0.4f : 0.7f;
        int grass = plain >= 1f ? Average.COLOR : blend(softWinterGrass(x, z), Average.COLOR, plain);
        return blend(color, grass, m.grassWinter * PATCH_STRENGTH);
    }

    private static int softWinterGrass(int x, int z) {
        float u = (x * 0.883f + z * 0.469f) / patchScale, v = (z * 0.883f - x * 0.469f) / patchScale;
        float straw = 0.35f * valueNoise(u / 12f, v / 12f, 0x57A1) + 0.65f * soft(valueNoise(u / 3.5f, v / 3.5f, 0x57A2));
        float dead = 0.4f * valueNoise(u / 14f, v / 14f, 0xDEA1) + 0.6f * soft(valueNoise(u / 4f, v / 4f, 0xDEA2));
        float green = 0.45f * valueNoise(u / 16f, v / 16f, 0x6EE1) + 0.55f * soft(valueNoise(u / 4.5f, v / 4.5f, 0x6EE2));
        int color = blend(STRAW_DARK, STRAW_PALE, ramp(straw, 0.35f, 0.65f));
        color = blend(color, DEAD_GRASS, ramp(dead, 0.50f, 0.64f));
        return blend(color, DULL_GREEN, ramp(green, 0.52f, 0.66f));
    }

    /** About what the game's 5x5 blending leaves of the smallest patches. */
    private static float soft(float noise) {
        return 0.5f + (noise - 0.5f) * 0.65f;
    }

    /** All the winter grass mixed together. */
    private static final class Average {
        static final int COLOR = average();

        private static int average() {
            long r = 0, g = 0, b = 0;
            int n = 0;
            for (int x = 0; x < 600; x += 7, n++) {
                for (int z = 0; z < 600; z += 7) {
                    int c = winterGrass(x, z, 1f);
                    r += c >> 16 & 0xFF;
                    g += c >> 8 & 0xFF;
                    b += c & 0xFF;
                }
            }
            n *= n;
            return (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
        }
    }

    /** Whether winter grass patches show at this time of year. */
    public static boolean grassIsPatchy() {
        Mix m = mix;
        return patchyGrass && m != null && m.grassWinter > 0f;
    }

    /** Leaves the patches out of grass colors looked up on this thread, until it's set back. */
    public static void withoutPatches(boolean off) {
        GRASS.get().off = off;
    }

    private static float ramp(float n, float from, float to) {
        return smooth(Math.max(0f, Math.min(1f, (n - from) / (to - from))));
    }

    /** Recently worked out grass patches. The game asks for the same spot many times: once for every block near it. */
    private static final class GrassPatches {
        private static final int SIZE = 4096;
        private final long[] spots = new long[SIZE];
        private final int[] colors = new int[SIZE];
        private float scale = -1f;
        private boolean off;

        int at(int x, int z) {
            float wanted = patchScale;
            if (scale != wanted) {
                scale = wanted;
                Arrays.fill(spots, Long.MIN_VALUE);
            }
            long spot = (long) x << 32 | z & 0xFFFFFFFFL;
            int i = x & 63 | (z & 63) << 6;
            if (spots[i] != spot) {
                colors[i] = winterGrass(x, z, wanted);
                spots[i] = spot;
            }
            return colors[i];
        }
    }

    private static final ThreadLocal<GrassPatches> GRASS = ThreadLocal.withInitial(GrassPatches::new);

    /** For the tests: mid-winter grass at x,z with the usual biome blending. */
    public static int winterGrassForTests(int x, int z) {
        return winterGrass(x, z, 1f);
    }

    public static int tintFoliage(int color) {
        Mix m = mix;
        return m == null || SeasonFreeMaps.neutralColors() ? color : tintFoliage(color, m);
    }

    private static int tintFoliage(int color, Mix m) {
        color = blend(color, SPRING_GREEN, m.leafSpring);
        color = blend(color, AUTUMN_LEAVES, m.leafAutumn);
        // Winter: whatever leaves remain are dead and brown.
        color = desaturate(color, m.leafWinter * 0.5f);
        return blend(color, WINTER_LEAVES, m.leafWinter * 0.85f);
    }

    private static final int AUTUMN_RED = 0xB8301C;
    private static final int AUTUMN_ORANGE = 0xDC6A1A;
    private static final int AUTUMN_YELLOW = 0xE8C02A;
    /** Size in blocks of the color patches: about one or two trees each. */
    private static final float PATCH_SIZE = 9f;
    /** Smaller patches on top, so one tree can be two colors. */
    private static final float TREE_SIZE = 3.5f;
    /** Year progress at which the autumn colors are full (they come in over the 15% before)... */
    private static final double AUTUMN_PEAK = 0.62;
    /** ...and at which the leaves are fully dead and brown (they turn over the 18% before). */
    private static final double DEAD_LEAVES = 0.87;

    /**
     * Leaves that turn in autumn, at x,y,z: red, orange or yellow from a smooth noise map, so
     * neighbouring trees turn different colors, with a little speckle from leaf to leaf. Birch
     * leans orange to yellow. The colors come in through early autumn, then fade straight into
     * dead brown for winter, never back through green. In spring the brown fades to green again.
     */
    public static int autumnLeaf(int color, int x, int y, int z, boolean birch) {
        Mix m = mix;
        return m == null || SeasonFreeMaps.neutralColors() ? color : autumnLeaf(color, x, y, z, birch, m);
    }

    private static int autumnLeaf(int color, int x, int y, int z, boolean birch, Mix m) {
        if (m.turned > 0f) color = blend(color, autumnColor(x, y, z, birch), m.turned);
        return blend(color, WINTER_LEAVES, m.dying);
    }

    /** For the tests: a leaf's whole seasonal color (biome tint, then autumn) at year progress {@code p}. */
    public static int leafColorForTests(int base, int x, int y, int z, boolean birch, double p) {
        Mix m = Mix.at(p);
        return autumnLeaf(tintFoliage(base, m), x, y, z, birch, m);
    }

    /** For the tests: the year progress the colors are drawn at. */
    public static double progressForTests() {
        Mix m = mix;
        return m != null ? m.progress : -1;
    }

    /** For the tests: the autumn color at x,y,z, before it's blended in. */
    public static int autumnColorForTests(int x, int y, int z, boolean birch) {
        return autumnColor(x, y, z, birch);
    }

    static int autumnColor(int x, int y, int z, boolean birch) {
        float n = 0.7f * valueNoise(x / PATCH_SIZE, z / PATCH_SIZE, 0x5EA5)
                + 0.3f * valueNoise(x / TREE_SIZE, z / TREE_SIZE, 0x1EAF);
        n = 0.5f + (n - 0.5f) * 1.9f; // spread it out, so all three colors show up, not mostly orange
        n += (hash(x, y * 31 + z, 0xC01) - 0.5f) * 0.12f;
        if (birch) n = 0.45f + n * 0.55f;
        n = Math.max(0f, Math.min(1f, n));
        return n < 0.5f ? blend(AUTUMN_RED, AUTUMN_ORANGE, n * 2f) : blend(AUTUMN_ORANGE, AUTUMN_YELLOW, (n - 0.5f) * 2f);
    }

    /** Smooth 2D value noise, 0..1. */
    private static float valueNoise(float fx, float fz, int seed) {
        int x0 = (int) Math.floor(fx), z0 = (int) Math.floor(fz);
        float tx = smooth(fx - x0), tz = smooth(fz - z0);
        float a = hash(x0, z0, seed), b = hash(x0 + 1, z0, seed);
        float c = hash(x0, z0 + 1, seed), d = hash(x0 + 1, z0 + 1, seed);
        float top = a + (b - a) * tx, bottom = c + (d - c) * tx;
        return top + (bottom - top) * tz;
    }

    private static float smooth(float t) {
        return t * t * (3f - 2f * t);
    }

    /** 0..1 from integer coordinates. */
    private static float hash(int x, int z, int seed) {
        int h = x * 374761393 + z * 668265263 + seed * 1442695041;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / 16777216f;
    }

    /** Pulls a color toward its own grey value by {@code t} (0..1). */
    static int desaturate(int c, float t) {
        if (t <= 0f) return c;
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        int grey = (r * 30 + g * 59 + b * 11) / 100;
        return blend(c, (c & 0xFF000000) | (grey << 16) | (grey << 8) | grey, t);
    }

    /** Smooth 0..1..0 bump centered on {@code center} with half-width {@code width}, wrapping around the year. */
    static float bump(double p, double center, double width) {
        double d = Math.abs(p - center);
        d = Math.min(d, 1.0 - d);
        if (d >= width) return 0f;
        double t = 1.0 - d / width;
        return (float) (t * t * (3 - 2 * t));
    }

    public static int blend(int a, int b, float t) {
        if (t <= 0f) return a;
        int r = (int) (((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = (int) (((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = (int) ((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return (a & 0xFF000000) | (r << 16) | (g << 8) | bl;
    }
}
