package com.seasons.network;

import com.seasons.SeasonsMod;
import com.seasons.season.SeasonCalendar;
import com.seasons.world.DryBiomes;
import com.seasons.world.Temperature;
import com.seasons.world.TemperatureBlend;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Server -> client: everything the client needs to compute the same calendar locally. */
public record SeasonSyncPayload(int daysPerSeason, float[] targetsFahrenheit, float hotWinterDay, float hotSummerDay,
                                float tropicalThreshold, long timeOffset, int blendRadius, float snowLineBlend,
                                boolean rainInDryBiomes)
        implements CustomPacketPayload {
    public static final Type<SeasonSyncPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SeasonSyncPayload> CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.daysPerSeason);
                for (int i = 0; i < 8; i++) buf.writeFloat(p.targetsFahrenheit[i]);
                buf.writeFloat(p.hotWinterDay);
                buf.writeFloat(p.hotSummerDay);
                buf.writeFloat(p.tropicalThreshold);
                buf.writeLong(p.timeOffset);
                buf.writeVarInt(p.blendRadius);
                buf.writeFloat(p.snowLineBlend);
                buf.writeBoolean(p.rainInDryBiomes);
            },
            buf -> {
                int days = buf.readVarInt();
                float[] targets = new float[8];
                for (int i = 0; i < 8; i++) targets[i] = buf.readFloat();
                return new SeasonSyncPayload(days, targets, buf.readFloat(), buf.readFloat(), buf.readFloat(),
                        buf.readLong(), buf.readVarInt(), buf.readFloat(), buf.readBoolean());
            });

    public static SeasonSyncPayload current() {
        return new SeasonSyncPayload(SeasonCalendar.daysPerSeason(), SeasonCalendar.targetsFahrenheit(),
                SeasonCalendar.hotWinterDayFahrenheit(), SeasonCalendar.hotSummerDayFahrenheit(),
                SeasonCalendar.tropicalThreshold(), SeasonCalendar.timeOffset(), TemperatureBlend.radius(),
                Temperature.snowLineBlendFahrenheit(), DryBiomes.rainInDryBiomes());
    }

    public void apply() {
        SeasonCalendar.configure(daysPerSeason, targetsFahrenheit, hotWinterDay, hotSummerDay, tropicalThreshold, timeOffset);
        if (TemperatureBlend.radius() != blendRadius) TemperatureBlend.setRadius(blendRadius);
        Temperature.setSnowLineBlendFahrenheit(snowLineBlend);
        DryBiomes.setRainInDryBiomes(rainInDryBiomes);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
