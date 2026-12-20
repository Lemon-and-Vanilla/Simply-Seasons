package com.seasons.world;

import net.minecraft.util.Mth;

/**
 * How long the ice on one spot of a lake lasts, for thaws nobody was there to see.
 *
 * <p>While you're near, ice only melts where it touches open water or the shore
 * ({@link SeasonalWorldTicker#thawIce}), so lakes thaw from the edges inward and big ones take days.
 * Far terrain and chunks that are catching up look at one column at a time and can't tell how far
 * the shore is. They go by the depth of the water instead: it's shallow near the shore. On top of
 * that some patches go sooner and some later, as they do up close. Measured on a million columns of
 * ice, this leaves about as much of it at any moment as melting it for real.
 */
public final class LakeThaw {
    /** Deeper water than this thaws no later. */
    public static final int MAX_DEPTH = 20;
    /** How many melts (of one block each) go by before the ice on no water at all would be gone, and more per block of depth. */
    private static final float SHORE = 0.3f, PER_BLOCK = 0.8f;
    /** How much the patches matter: some ice lasts several times as long as other ice on water as deep. */
    private static final float PATCHY = 2f;

    private LakeThaw() {}

    /**
     * How many melts it takes until the ice here is gone, where one melt is the time a single block
     * of ice touching water lasts on average.
     *
     * @param depth blocks of water, the ice included
     */
    public static float melts(int depth, int x, int z) {
        float patch = 0.7f * patches(x, z, 20f) + 0.3f * patches(x + 999, z, 7f);
        return (SHORE + PER_BLOCK * Math.min(MAX_DEPTH, depth)) * (float) Math.exp(PATCHY * (2f * patch - 1f));
    }

    /** How fast the ice goes, as a share of a single block's pace, for it to be half gone (and count as water) after that many melts. */
    public static float pace(float melts) {
        return 0.5f / melts;
    }

    /** Smooth 0..1 patches about {@code size} blocks across, the same every time. */
    private static float patches(int x, int z, float size) {
        float fx = x / size, fz = z / size;
        int cx = Mth.floor(fx), cz = Mth.floor(fz);
        float a = Mth.smoothstep(fx - cx), b = Mth.smoothstep(fz - cz);
        return Mth.lerp(b, Mth.lerp(a, random(cx, cz), random(cx + 1, cz)), Mth.lerp(a, random(cx, cz + 1), random(cx + 1, cz + 1)));
    }

    private static float random(int x, int z) {
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return (h >>> 40) / (float) (1 << 24);
    }
}
