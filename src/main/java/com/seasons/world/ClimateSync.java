package com.seasons.world;

import com.seasons.network.ClimateCellsPayload;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sends each player the temperature blends around them ({@link TemperatureBlend}), nearest first,
 * out to a little past their view distance (and at least 256 blocks, for the temperature map).
 */
public final class ClimateSync {
    private static final int INTERVAL = 5;
    /** 16-block cells worked out and sent per player per round, so joining doesn't stall the server. */
    private static final int BUDGET = 192;
    /** Past this many sent cells, start over (the client drops its copy too). */
    private static final int MAX_SENT = 40_000;

    private static final Map<UUID, Tracker> TRACKERS = new HashMap<>();

    private static final class Tracker {
        ResourceKey<Level> dimension;
        int spacing;
        final LongOpenHashSet sent = new LongOpenHashSet();
        boolean resetPending = true;
        /** Everything within {@link #doneReach} cells of this cell has been sent: nothing to look for until the player moves. */
        boolean done;
        int doneX, doneZ, doneReach;

        void reset() {
            sent.clear();
            resetPending = true;
            done = false;
        }
    }

    private ClimateSync() {}

    public static synchronized void tick(MinecraftServer server) {
        if (server.getTickCount() % INTERVAL != 0) return;
        int radius = TemperatureBlend.radius();
        if (radius <= 0) return;
        int s = TemperatureBlend.spacing();
        int reach = Math.max(server.getPlayerList().getViewDistance() + 2, 17) * 16;
        int r = reach / s + 1;
        // The same area per round whatever the cell size.
        int budget = BUDGET * (16 / s) * (16 / s);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!ServerPlayNetworking.canSend(player, ClimateCellsPayload.TYPE)) continue;
            ServerLevel level = player.level();
            if (!Temperature.hasSeasons(level)) continue;
            Tracker t = TRACKERS.computeIfAbsent(player.getUUID(), u -> new Tracker());
            if (t.dimension != level.dimension() || t.spacing != s || t.sent.size() > MAX_SENT) {
                t.dimension = level.dimension();
                t.spacing = s;
                t.reset();
            }
            int pcx = Math.floorDiv(player.getBlockX(), s), pcz = Math.floorDiv(player.getBlockZ(), s);
            if (t.done && t.doneX == pcx && t.doneZ == pcz && t.doneReach >= r && !t.resetPending) continue;
            LongArrayList keys = new LongArrayList();
            List<TemperatureBlend.Blend> blends = new ArrayList<>();
            // Rings outward from the player, so the nearest cells arrive first.
            boolean full = false;
            for (int ring = 0; ring <= r && !full; ring++) {
                for (int dx = -ring; dx <= ring && !full; dx++) {
                    // Only the cells on the ring itself: its two end columns whole, and the ends of the others.
                    int step = Math.abs(dx) == ring ? 1 : Math.max(1, 2 * ring);
                    for (int dz = -ring; dz <= ring; dz += step) {
                        long key = TemperatureBlend.key(pcx + dx, pcz + dz);
                        if (!t.sent.add(key)) continue;
                        keys.add(key);
                        blends.add(TemperatureBlend.cellBlend(level, pcx + dx, pcz + dz));
                        if (keys.size() >= budget) {
                            full = true;
                            break;
                        }
                    }
                }
            }
            t.done = !full;
            t.doneX = pcx;
            t.doneZ = pcz;
            t.doneReach = r;
            if (keys.isEmpty() && !t.resetPending) continue;
            ServerPlayNetworking.send(player, new ClimateCellsPayload(t.resetPending, s, keys.toLongArray(),
                    blends.toArray(new TemperatureBlend.Blend[0])));
            t.resetPending = false;
        }
    }

    public static synchronized void forget(ServerPlayer player) {
        TRACKERS.remove(player.getUUID());
    }

    /** Sends everything again (settings changed, or cached blends were dropped). */
    public static synchronized void resetAll() {
        for (Tracker t : TRACKERS.values()) t.reset();
    }

    public static synchronized void clear() {
        TRACKERS.clear();
    }
}
