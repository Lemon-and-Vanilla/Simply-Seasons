package com.seasons;

import com.seasons.command.SeasonCommand;
import com.seasons.config.SeasonsConfig;
import com.seasons.far.FarBiomes;
import com.seasons.network.FarBiomesPayload;
import com.seasons.network.FarRequestPayload;
import com.seasons.network.FarWeatherPayload;
import com.seasons.network.SeasonSyncPayload;
import com.seasons.world.Temperature;
import com.seasons.world.ClimateSync;
import com.seasons.world.DryBiomes;
import com.seasons.network.ClimateCellsPayload;
import com.seasons.player.PlayerTemperature;
import com.seasons.season.DayLength;
import com.seasons.season.Season;
import com.seasons.season.SeasonCalendar;
import com.seasons.season.SeasonState;
import com.seasons.season.SeasonalWeather;
import com.seasons.world.BuriedPlants;
import com.seasons.world.SnowCatchUp;
import com.seasons.world.SeasonalWorldTicker;
import com.seasons.world.TemperatureBlend;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SeasonsMod implements ModInitializer {
    public static final String MOD_ID = "simplyseasons";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static Season lastAnnounced = null;

    @Override
    public void onInitialize() {
        SeasonsConfig.load();
        PayloadTypeRegistry.clientboundPlay().register(SeasonSyncPayload.TYPE, SeasonSyncPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ClimateCellsPayload.TYPE, ClimateCellsPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(FarWeatherPayload.TYPE, FarWeatherPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(FarBiomesPayload.TYPE, FarBiomesPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(FarRequestPayload.TYPE, FarRequestPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(FarRequestPayload.TYPE,
                (payload, context) -> FarBiomes.onRequest(context.player(), payload));
        Legacy.init(); // before anything else that reacts to chunks loading
        BuriedPlants.init();
        SnowCatchUp.init();

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            TemperatureBlend.setContext(server.overworld());
            SeasonState.get(server).settleStart(server.overworld().getGameTime(), SeasonsConfig.get().daysPerSeason);
            applyConfig(server);
            DayLength.tick(server.overworld());
            lastAnnounced = SeasonCalendar.season();
            LOGGER.info("Seasons active: {} day {}", lastAnnounced.id(), SeasonCalendar.dayOfSeason());
        });
        // Chunks that are ticking are up to date; record that before the world saves.
        ServerLifecycleEvents.SERVER_STOPPING.register(SnowCatchUp::stampAllTicking);
        ServerLifecycleEvents.SERVER_STOPPING.register(DayLength::release);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            SeasonCalendar.deactivate();
            SnowCatchUp.clear();
            ClimateSync.clear();
            FarBiomes.clear();
            TemperatureBlend.setContext(null);
            TemperatureBlend.clearCaches();
            lastAnnounced = null;
        });

        ServerTickEvents.START_SERVER_TICK.register(server -> SnowCatchUp.startTick());
        // Temperature lookups on the server thread sample biomes from the level being ticked
        // (and the overworld in between, e.g. for commands and chunk loads).
        ServerTickEvents.START_LEVEL_TICK.register(TemperatureBlend::setContext);
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (level.dimension() == Level.OVERWORLD) {
                SeasonCalendar.update(level.getOverworldClockTime());
                DayLength.tick(level); // before the log, which notes the speed the clock runs at from here
                SnowCatchUp.recordWeather(level);
                SeasonalWeather.tick(level);
            }
            SnowCatchUp.tick(level);
            TemperatureBlend.setContext(level.getServer().overworld());
        });
        // Chunks that were unloaded (or are brand new) replay the weather they missed when they load.
        ServerChunkEvents.CHUNK_LOAD.register(SnowCatchUp::onChunkLoad);
        ServerChunkEvents.CHUNK_UNLOAD.register(SnowCatchUp::onChunkUnload);
        // Chunks that stayed loaded but weren't ticked (beyond simulation distance) missed it too:
        // SnowCatchUp watches which chunks the game ticks, and catches them up when they start.
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            PlayerTemperature.tick(server);
            ClimateSync.tick(server);
            FarBiomes.tick(server);
            announceSeasonChange(server);
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> sync(handler.getPlayer()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            PlayerTemperature.forget(handler.getPlayer());
            ClimateSync.forget(handler.getPlayer());
            FarBiomes.forget(handler.getPlayer());
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) -> SeasonCommand.register(dispatcher));
    }

    /** Pushes config + saved calendar offset into the calendar and resyncs all players. */
    public static void applyConfig(MinecraftServer server) {
        SeasonsConfig cfg = SeasonsConfig.get();
        SeasonCalendar.configure(cfg.daysPerSeason, cfg.seasonTargetsFahrenheit(), cfg.hotBiomeWinterDayFahrenheit,
                cfg.hotBiomeSummerDayFahrenheit, cfg.tropicalThreshold, SeasonState.get(server).timeOffset());
        if (TemperatureBlend.radius() != cfg.temperatureBlendRadius) TemperatureBlend.setRadius(cfg.temperatureBlendRadius);
        Temperature.setSnowLineBlendFahrenheit(cfg.snowLineBlendFahrenheit);
        DryBiomes.setRainInDryBiomes(cfg.rainInDryBiomes);
        SeasonalWorldTicker.setTickRate(cfg.worldTickRate);
        SeasonCalendar.update(server.overworld().getOverworldClockTime());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) sync(player);
    }

    private static void sync(ServerPlayer player) {
        if (ServerPlayNetworking.canSend(player, SeasonSyncPayload.TYPE)) {
            ServerPlayNetworking.send(player, SeasonSyncPayload.current());
        }
    }

    private static void announceSeasonChange(MinecraftServer server) {
        Season now = SeasonCalendar.season();
        if (lastAnnounced != null && now != lastAnnounced) {
            server.getPlayerList().broadcastSystemMessage(Component.literal("The season turns: ")
                    .withStyle(ChatFormatting.GRAY).append(SeasonCommand.seasonName(now)), false);
        }
        lastAnnounced = now;
    }
}
