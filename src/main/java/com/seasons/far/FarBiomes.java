package com.seasons.far;

import com.seasons.SeasonsMod;
import com.seasons.network.FarBiomesPayload;
import com.seasons.network.FarRequestPayload;
import com.seasons.network.FarWeatherPayload;
import com.seasons.season.SeasonCalendar;
import com.seasons.season.WeatherHistory;
import com.seasons.world.Temperature;
import com.seasons.world.TemperatureBlend;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.QuartPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.NoiseBiomeResolver;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Server side of far terrain: answers players who draw land far beyond their loaded chunks (with
 * Distant Horizons). They get the recent weather log, again whenever the weather changes, and a
 * coarse map of biome temperatures, one value per {@link #CELL} blocks, in tiles as they ask.
 *
 * <p>The biome map comes straight from the world generator, worked out on background threads, so
 * it never loads a chunk or holds up the server. Nothing happens for players who don't ask.
 */
public final class FarBiomes {
    /** Blocks per cell, cells per tile side, blocks per tile side, and cells per tile. */
    public static final int CELL = 64, SIDE = 16, TILE = CELL * SIDE, CELLS = SIDE * SIDE;
    /** Farthest a tile may be from the player asking for it. */
    public static final int MAX_DISTANCE = 512 * 16 + 3 * TILE;
    /** Most tiles one player can be waiting for. */
    private static final int MAX_WAITING = 512;
    private static final int MAX_KEPT = 4096;
    /** The weather log is sent at most this often (ticks), however often it changes. */
    private static final int WEATHER_INTERVAL = 40;

    private record TileKey(ResourceKey<Level> dimension, long tile) {}

    private static final class Watcher {
        int historyVersion = Integer.MIN_VALUE;
        SnowForecast.Rates rates;
        int waiting;
    }

    // Both used on the server thread only.
    private static final Map<UUID, Watcher> WATCHERS = new HashMap<>();
    private static final Map<TileKey, CompletableFuture<float[]>> TILES = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<TileKey, CompletableFuture<float[]>> eldest) {
            return size() > MAX_KEPT;
        }
    };

    private FarBiomes() {}

    public static void onRequest(ServerPlayer player, FarRequestPayload request) {
        Watcher watcher = WATCHERS.computeIfAbsent(player.getUUID(), u -> new Watcher());
        ServerLevel level = player.level();
        if (level.dimension() != request.dimension() || !Temperature.hasSeasons(level)) return;
        for (long tile : request.tiles()) {
            double dx = (TemperatureBlend.keyX(tile) + 0.5) * TILE - player.getX();
            double dz = (TemperatureBlend.keyZ(tile) + 0.5) * TILE - player.getZ();
            if (Math.max(Math.abs(dx), Math.abs(dz)) > MAX_DISTANCE || watcher.waiting >= MAX_WAITING) continue;
            watcher.waiting++;
            tile(level, tile).whenCompleteAsync((bases, error) -> {
                watcher.waiting--;
                if (error != null) {
                    SeasonsMod.LOGGER.warn("Couldn't work out the biomes of far terrain", error);
                } else if (!player.hasDisconnected() && ServerPlayNetworking.canSend(player, FarBiomesPayload.TYPE)) {
                    ServerPlayNetworking.send(player, new FarBiomesPayload(request.dimension(), tile, bases));
                }
            }, level.getServer());
        }
    }

    private static CompletableFuture<float[]> tile(ServerLevel level, long tile) {
        return TILES.computeIfAbsent(new TileKey(level.dimension(), tile), k -> {
            var chunks = level.getChunkSource();
            // Up near the build limit every column reports its surface biome, never a cave biome.
            int y = QuartPos.fromBlock(level.getMaxY() - 8);
            return CompletableFuture.supplyAsync(() -> sample(
                    chunks.getGenerator().getBiomeSource().createUncachedResolver(chunks.randomState()), tile, y), Util.backgroundExecutor());
        });
    }

    private static float[] sample(NoiseBiomeResolver biomes, long tile, int quartY) {
        float[] bases = new float[CELLS];
        int x0 = TemperatureBlend.keyX(tile) * TILE + CELL / 2, z0 = TemperatureBlend.keyZ(tile) * TILE + CELL / 2;
        for (int cz = 0; cz < SIDE; cz++) {
            for (int cx = 0; cx < SIDE; cx++) {
                bases[cz * SIDE + cx] = biomes.getNoiseBiome(QuartPos.fromBlock(x0 + cx * CELL), quartY,
                        QuartPos.fromBlock(z0 + cz * CELL)).value().getBaseTemperature();
            }
        }
        return bases;
    }

    /** Sends the weather log to the players who asked, when it or the settings have changed since. */
    public static void tick(MinecraftServer server) {
        if (WATCHERS.isEmpty() || server.getTickCount() % WEATHER_INTERVAL != 0) return;
        WeatherHistory history = WeatherHistory.get(server);
        if (history.isEmpty()) return;
        SnowForecast.Rates rates = SnowForecast.Rates.current();
        FarWeatherPayload payload = null;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Watcher watcher = WATCHERS.get(player.getUUID());
            if (watcher == null || !ServerPlayNetworking.canSend(player, FarWeatherPayload.TYPE)) continue;
            if (watcher.historyVersion == history.version() && rates.equals(watcher.rates)) continue;
            watcher.historyVersion = history.version();
            watcher.rates = rates;
            if (payload == null) {
                long from = server.overworld().getGameTime() - rates.days() * SeasonCalendar.TICKS_PER_DAY;
                payload = new FarWeatherPayload(rates, history.segmentsFrom(from));
            }
            ServerPlayNetworking.send(player, payload);
        }
    }

    public static void forget(ServerPlayer player) {
        WATCHERS.remove(player.getUUID());
    }

    public static void clear() {
        WATCHERS.clear();
        TILES.clear();
    }
}
