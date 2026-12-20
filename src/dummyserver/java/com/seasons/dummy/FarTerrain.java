package com.seasons.dummy;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Reads the terrain Distant Horizons has stored, by reflection so the dummy server also builds and runs without it. */
final class FarTerrain {
    private FarTerrain() {}

    private static final String API = "com.seibel.distanthorizons.api.";
    private static final String CORE = "com.seibel.distanthorizons.core.";
    /** Columns compared per chunk side; every 5th block is plenty for a share. */
    private static final int STEP = 5;

    /**
     * How much of the land around a spot is under snow: in the world (only chunks that are loaded),
     * and as Distant Horizons would show it. Open water and columns it has no data for are left out.
     */
    static String compare(MinecraftServer server, int centerX, int centerZ, int chunks) {
        try {
            ServerLevel level = server.overworld();
            Object wrapper = wrapper(level);
            Object repo = Class.forName(API + "DhApi$Delayed").getField("terrainRepo").get(null);
            Object cache = Class.forName(API + "interfaces.data.IDhApiTerrainDataRepo").getMethod("createSoftCache").invoke(repo);
            var column = Class.forName(API + "interfaces.data.IDhApiTerrainDataRepo").getMethod("getColumnDataAtBlockPos",
                    Class.forName(API + "interfaces.world.IDhApiLevelWrapper"), int.class, int.class,
                    Class.forName(API + "interfaces.data.IDhApiTerrainDataCache"));
            int real = 0, realSnow = 0, far = 0, farSnow = 0, missing = 0, both = 0, differ = 0;
            int reach = chunks * 16;
            for (int x = centerX - reach; x < centerX + reach; x += STEP) {
                for (int z = centerZ - reach; z < centerZ + reach; z += STEP) {
                    Boolean inWorld = null;
                    if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) != null) {
                        inWorld = snowy(level.getBlockState(level.getHeightmapPos(Heightmap.Types.WORLD_SURFACE, new BlockPos(x, 0, z)).below()));
                        if (inWorld != null) { real++; if (inWorld) realSnow++; }
                    }
                    Boolean inFar = surface(column.invoke(repo, wrapper, x, z, cache));
                    if (inFar == null) { missing++; continue; }
                    far++;
                    if (inFar) farSnow++;
                    if (inWorld != null) { both++; if (!inWorld.equals(inFar)) differ++; }
                }
            }
            return String.format("snow in the world %s, in Distant Horizons %s (%d columns, %d water or missing), differing %s",
                    share(realSnow, real), share(farSnow, far), far, missing, share(differ, both));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("The Distant Horizons check needs updating for this version", e);
        }
    }

    /** Starts the same work as "/dh pregen start": generating far terrain around 0, 0. */
    static void pregen(MinecraftServer server, int chunks) {
        try {
            Class<?> pos = Class.forName(CORE + "pos.blockPos.DhBlockPos2D");
            for (var method : Class.forName(CORE + "generation.PregenManager").getMethods()) {
                if (!method.getName().equals("startPregen")) continue;
                method.invoke(pregenManager(), wrapper(server.overworld()), pos.getConstructor(int.class, int.class).newInstance(0, 0), chunks);
                return;
            }
            throw new NoSuchMethodException("startPregen");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("The Distant Horizons pregeneration needs updating for this version", e);
        }
    }

    static String pregenStatus() {
        try {
            Object manager = pregenManager();
            return String.valueOf(manager.getClass().getMethod("getStatusString").invoke(manager));
        } catch (ReflectiveOperationException e) {
            return e.toString();
        }
    }

    private static Object pregenManager() throws ReflectiveOperationException {
        Object world = Class.forName(CORE + "api.internal.SharedApi").getMethod("tryGetDhServerWorld").invoke(null);
        return world.getClass().getMethod("getPregenManager").invoke(world);
    }

    private static Object wrapper(ServerLevel level) throws ReflectiveOperationException {
        Object proxy = Class.forName(API + "DhApi$Delayed").getField("worldProxy").get(null);
        var all = (Iterable<?>) Class.forName(API + "interfaces.world.IDhApiWorldProxy").getMethod("getAllLoadedLevelWrappers").invoke(proxy);
        var unwrap = Class.forName(API + "interfaces.IDhApiUnsafeWrapper").getMethod("getWrappedMcObject");
        for (Object one : all) if (unwrap.invoke(one) == level) return one;
        throw new IllegalStateException("Distant Horizons hasn't loaded the overworld");
    }

    private static Boolean surface(Object result) throws ReflectiveOperationException {
        Object[] points = (Object[]) result.getClass().getField("payload").get(result);
        if (points == null) return null;
        var unwrap = Class.forName(API + "interfaces.IDhApiUnsafeWrapper").getMethod("getWrappedMcObject");
        Object top = null;
        int topY = Integer.MIN_VALUE;
        for (Object point : points) {
            if (point == null) continue;
            Object state = point.getClass().getField("blockStateWrapper").get(point);
            Object block = state == null ? null : unwrap.invoke(state);
            int y = point.getClass().getField("topYBlockPos").getInt(point);
            if (block instanceof BlockState b && !b.isAir() && y > topY) { topY = y; top = b; }
        }
        return top == null ? null : snowy((BlockState) top);
    }

    /** Null for water, which never holds snow and would only blur the shares. */
    private static Boolean snowy(BlockState state) {
        if (!state.getFluidState().isEmpty() || state.is(Blocks.ICE)) return null;
        return state.is(Blocks.SNOW) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.POWDER_SNOW);
    }

    private static String share(int part, int whole) {
        return whole == 0 ? "n/a" : String.format("%.1f%%", 100.0 * part / whole);
    }
}
