package com.seasons.dummy;

import com.seasons.SeasonsMod;
import com.seasons.config.SeasonsConfig;
import com.seasons.far.FarBiomes;
import com.seasons.network.ClimateCellsPayload;
import com.seasons.network.FarBiomesPayload;
import com.seasons.network.FarRequestPayload;
import com.seasons.network.FarWeatherPayload;
import com.seasons.network.SeasonSyncPayload;
import com.seasons.world.SeasonalWorldTicker;
import com.seasons.world.SnowCatchUp;
import com.seasons.world.TemperatureBlend;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** Everything that touches the Seasons mod itself, kept apart so the server also runs without it. */
final class SeasonsHooks {
    private SeasonsHooks() {}

    /** Uses the mod's default settings, whatever run/config/simplyseasons.json says (the file is left alone). */
    static void useDefaults(MinecraftServer server) throws ReflectiveOperationException {
        Field instance = SeasonsConfig.class.getDeclaredField("instance");
        instance.setAccessible(true);
        instance.set(null, new SeasonsConfig());
        SeasonsMod.applyConfig(server);
    }

    /** Makes the server believe this player has the mod installed, so it's sent the mod's packets. */
    @SuppressWarnings("unchecked")
    static void pretendModded(ServerPlayer player) throws ReflectiveOperationException {
        Class<?> impl = Class.forName("net.fabricmc.fabric.impl.networking.server.ServerNetworkingImpl");
        Object addon = null;
        for (var method : impl.getMethods()) {
            if (method.getName().equals("getAddon") && method.getParameterTypes()[0].isInstance(player.connection)) {
                addon = method.invoke(null, player.connection);
            }
        }
        for (Class<?> c = addon.getClass(); c != null; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (!field.getName().equals("sendableChannels")) continue;
                field.setAccessible(true);
                Set<Identifier> channels = (Set<Identifier>) field.get(addon);
                channels.add(SeasonSyncPayload.TYPE.id());
                channels.add(ClimateCellsPayload.TYPE.id());
                channels.add(FarWeatherPayload.TYPE.id());
                channels.add(FarBiomesPayload.TYPE.id());
                return;
            }
        }
        throw new NoSuchFieldException("sendableChannels");
    }

    /** Asks for every tile of the far terrain map within 256 chunks of each player, as their game would. */
    static void askForFarTerrain(List<FakePlayer> players) {
        int reach = 256 * 16 / FarBiomes.TILE;
        for (FakePlayer fake : players) {
            ServerPlayer player = fake.player;
            int x = Math.floorDiv(player.getBlockX(), FarBiomes.TILE), z = Math.floorDiv(player.getBlockZ(), FarBiomes.TILE);
            long[] tiles = new long[(2 * reach + 1) * (2 * reach + 1)];
            int n = 0;
            for (int dx = -reach; dx <= reach; dx++) {
                for (int dz = -reach; dz <= reach; dz++) tiles[n++] = TemperatureBlend.key(x + dx, z + dz);
            }
            for (int from = 0; from < n; from += FarRequestPayload.MAX_TILES) {
                FarBiomes.onRequest(player, new FarRequestPayload(player.level().dimension(),
                        Arrays.copyOfRange(tiles, from, Math.min(n, from + FarRequestPayload.MAX_TILES))));
            }
        }
    }

    static int ready(MinecraftServer server) {
        return SnowCatchUp.pendingReadyOverworld(server);
    }

    static long caughtUp() {
        return SnowCatchUp.replayChunks;
    }

    static void speed(int times) {
        SeasonalWorldTicker.speedForTests = times;
    }
}
