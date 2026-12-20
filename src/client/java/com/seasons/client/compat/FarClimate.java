package com.seasons.client.compat;

import com.seasons.far.FarBiomes;
import com.seasons.world.TemperatureBlend;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One dimension's climate far beyond the loaded chunks, from the coarse biome map the server sends
 * ({@link FarBiomes}). Blends biomes over the same distance as {@link TemperatureBlend}, on a wider
 * grid, so the far snow line runs on from the near one instead of following biome edges.
 * Filled in on the client thread, and read by the threads that draw far terrain.
 */
final class FarClimate {
    private final Map<Long, float[]> tiles = new ConcurrentHashMap<>();
    /** Blends worked out so far, for one blend radius. */
    private volatile Cells cells = new Cells(-1);

    private record Cells(int radius, Map<Long, TemperatureBlend.Blend> blends) {
        Cells(int radius) {
            this(radius, new ConcurrentHashMap<>());
        }
    }

    void accept(long tile, float[] bases) {
        if (bases.length == FarBiomes.CELLS) tiles.put(tile, bases);
    }

    boolean has(long tile) {
        return tiles.containsKey(tile);
    }

    /** Drops tiles more than {@code keep} tiles from this one, so a long journey doesn't fill memory. */
    void forgetBeyond(int tileX, int tileZ, int keep) {
        boolean dropped = tiles.keySet().removeIf(t -> Math.abs(TemperatureBlend.keyX(t) - tileX) > keep
                || Math.abs(TemperatureBlend.keyZ(t) - tileZ) > keep);
        if (dropped) cells = new Cells(-1);
    }

    /** The climate around a spot, or null if the server hasn't sent that area (yet). */
    TemperatureBlend.Sample at(int x, int z) {
        int radius = TemperatureBlend.radius();
        Cells mine = cells;
        if (mine.radius != radius) cells = mine = new Cells(radius);
        int size = FarBiomes.CELL;
        // Cell centres sit at size*n + size/2; find the cells whose centres surround the spot.
        int px = x - size / 2, pz = z - size / 2;
        int x0 = Math.floorDiv(px, size), z0 = Math.floorDiv(pz, size);
        TemperatureBlend.Blend a = blend(mine, x0, z0), b = blend(mine, x0 + 1, z0);
        TemperatureBlend.Blend c = blend(mine, x0, z0 + 1), d = blend(mine, x0 + 1, z0 + 1);
        if (a == null || b == null || c == null || d == null) return null;
        float tx = Math.floorMod(px, size) / (float) size, tz = Math.floorMod(pz, size) / (float) size;
        return new TemperatureBlend.Sample(new TemperatureBlend.Blend[]{a, b, c, d},
                new float[]{(1 - tx) * (1 - tz), tx * (1 - tz), (1 - tx) * tz, tx * tz});
    }

    private TemperatureBlend.Blend blend(Cells cells, int cx, int cz) {
        long key = TemperatureBlend.key(cx, cz);
        TemperatureBlend.Blend blend = cells.blends.get(key);
        if (blend != null) return blend;
        blend = compute(cells.radius, cx, cz);
        if (blend == null) return null;
        // Keep the first one made: forecasts are filed under the blend object.
        TemperatureBlend.Blend first = cells.blends.putIfAbsent(key, blend);
        return first != null ? first : blend;
    }

    private TemperatureBlend.Blend compute(int radius, int cx, int cz) {
        int n = radius / FarBiomes.CELL;
        float[] bases = new float[8], weights = new float[8];
        int distinct = 0;
        float total = 0f;
        for (int dx = -n; dx <= n; dx++) {
            for (int dz = -n; dz <= n; dz++) {
                // The same cone as TemperatureBlend: the spot itself counts most, fading out at the radius.
                float w = 1f - (float) Math.sqrt(dx * dx + dz * dz) * FarBiomes.CELL / (radius + TemperatureBlend.spacing());
                if (w <= 0f) continue;
                float base = base(cx + dx, cz + dz);
                if (Float.isNaN(base)) return null;
                int j = 0;
                while (j < distinct && bases[j] != base) j++;
                if (j == distinct) {
                    if (distinct == bases.length) {
                        bases = java.util.Arrays.copyOf(bases, distinct * 2);
                        weights = java.util.Arrays.copyOf(weights, distinct * 2);
                    }
                    bases[distinct++] = base;
                }
                weights[j] += w;
                total += w;
            }
        }
        if (distinct == 1) return TemperatureBlend.Blend.single(bases[0]);
        for (int j = 0; j < distinct; j++) weights[j] /= total;
        return new TemperatureBlend.Blend(java.util.Arrays.copyOf(bases, distinct), java.util.Arrays.copyOf(weights, distinct));
    }

    private float base(int cx, int cz) {
        int side = FarBiomes.SIDE;
        float[] tile = tiles.get(TemperatureBlend.key(Math.floorDiv(cx, side), Math.floorDiv(cz, side)));
        return tile == null ? Float.NaN : tile[Math.floorMod(cz, side) * side + Math.floorMod(cx, side)];
    }
}
