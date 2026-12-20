package com.seasons.player;

import com.seasons.config.SeasonsConfig;
import com.seasons.season.SeasonCalendar;
import com.seasons.world.Temperature;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Applies the felt temperature to players. Deep cold builds up the vanilla freezing effect
 * (frosty screen, then freeze damage); extreme heat drains hunger faster.
 */
public final class PlayerTemperature {
    private static final Map<UUID, Float> FELT = new ConcurrentHashMap<>();

    private PlayerTemperature() {}

    public static void tick(MinecraftServer server) {
        SeasonsConfig cfg = SeasonsConfig.get();
        if (!cfg.enablePlayerTemperature || !SeasonCalendar.isActive()) return;

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator() || player.isCreative() || !player.isAlive()) continue;
            if (!Temperature.hasSeasons(player.level())) {
                FELT.remove(player.getUUID());
                continue;
            }

            // The block scan is the expensive part; refresh twice a second.
            Float felt = FELT.get(player.getUUID());
            if (felt == null || (player.tickCount + player.getId()) % 10 == 0) {
                felt = Temperature.feltCelsius(player);
                FELT.put(player.getUUID(), felt);
            }

            if (felt < cfg.freezingPointCelsius && player.canFreeze()) {
                // Vanilla thaws by 2/tick outside powder snow, so anything above 2 is a net chill.
                int chill = 2 + Math.min(3, 1 + (int) ((cfg.freezingPointCelsius - felt) / 8f));
                int cap = player.getTicksRequiredToFreeze() + 20;
                player.setTicksFrozen(Math.min(cap, player.getTicksFrozen() + chill));
            } else if (felt > cfg.heatStrokeCelsius && !player.isInWater()) {
                player.causeFoodExhaustion(0.01f + (felt - cfg.heatStrokeCelsius) * 0.001f);
            }
        }
    }

    public static void forget(ServerPlayer player) {
        FELT.remove(player.getUUID());
    }
}
