package com.seasons.network;

import com.seasons.SeasonsMod;
import com.seasons.far.SnowForecast;
import com.seasons.season.WeatherHistory;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * Server -> client: the recent weather log and the snow settings, for players who draw far terrain.
 * Their game works out from it how much snow and ice lies on land that isn't loaded.
 */
public record FarWeatherPayload(SnowForecast.Rates rates, List<WeatherHistory.Segment> segments) implements CustomPacketPayload {
    // Named _2 since 1.0.30 changed the format, so games and servers with older versions ignore each other's.
    public static final Type<FarWeatherPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "far_weather_2"));

    public static final StreamCodec<RegistryFriendlyByteBuf, FarWeatherPayload> CODEC = StreamCodec.of(
            (buf, p) -> {
                SnowForecast.Rates r = p.rates;
                buf.writeFloat(r.snow());
                buf.writeFloat(r.vanillaSnow());
                buf.writeFloat(r.melt());
                buf.writeFloat(r.freeze());
                buf.writeBoolean(r.blizzards());
                buf.writeFloat(r.blizzardSpeed());
                buf.writeVarInt(r.maxLayers());
                buf.writeVarInt(r.blizzardMaxLayers());
                buf.writeBoolean(r.freezesSeagrass());
                buf.writeBoolean(r.buriesPlants());
                buf.writeVarInt(r.days());
                buf.writeVarInt(p.segments.size());
                for (WeatherHistory.Segment s : p.segments) {
                    buf.writeLong(s.start());
                    buf.writeLong(s.calendar());
                    buf.writeFloat(s.rate());
                    buf.writeBoolean(s.raining());
                    buf.writeBoolean(s.thundering());
                }
            },
            buf -> {
                SnowForecast.Rates rates = new SnowForecast.Rates(buf.readFloat(), buf.readFloat(), buf.readFloat(),
                        buf.readFloat(), buf.readBoolean(), buf.readFloat(), buf.readVarInt(), buf.readVarInt(),
                        buf.readBoolean(), buf.readBoolean(), buf.readVarInt());
                int n = buf.readVarInt();
                List<WeatherHistory.Segment> segments = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    segments.add(new WeatherHistory.Segment(buf.readLong(), buf.readLong(), buf.readFloat(),
                            buf.readBoolean(), buf.readBoolean()));
                }
                return new FarWeatherPayload(rates, segments);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
