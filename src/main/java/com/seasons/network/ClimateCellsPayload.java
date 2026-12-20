package com.seasons.network;

import com.seasons.SeasonsMod;
import com.seasons.world.TemperatureBlend;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Server -> client: temperature blends for grid cells around the player ({@link TemperatureBlend}),
 * which the client can't work out itself because it only knows the biomes in its loaded chunks.
 * {@code reset} tells the client to drop the blends it has first (new world, new settings).
 */
public record ClimateCellsPayload(boolean reset, int spacing, long[] keys, TemperatureBlend.Blend[] blends)
        implements CustomPacketPayload {
    public static final Type<ClimateCellsPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "climate"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ClimateCellsPayload> CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBoolean(p.reset);
                buf.writeVarInt(p.spacing);
                buf.writeVarInt(p.keys.length);
                for (int i = 0; i < p.keys.length; i++) {
                    buf.writeLong(p.keys[i]);
                    TemperatureBlend.Blend b = p.blends[i];
                    buf.writeVarInt(b.bases().length);
                    for (int j = 0; j < b.bases().length; j++) {
                        buf.writeFloat(b.bases()[j]);
                        buf.writeFloat(b.weights()[j]);
                    }
                }
            },
            buf -> {
                boolean reset = buf.readBoolean();
                int spacing = buf.readVarInt();
                int n = buf.readVarInt();
                long[] keys = new long[n];
                TemperatureBlend.Blend[] blends = new TemperatureBlend.Blend[n];
                for (int i = 0; i < n; i++) {
                    keys[i] = buf.readLong();
                    int m = buf.readVarInt();
                    float[] bases = new float[m], weights = new float[m];
                    for (int j = 0; j < m; j++) {
                        bases[j] = buf.readFloat();
                        weights[j] = buf.readFloat();
                    }
                    blends[i] = m == 1 ? TemperatureBlend.Blend.single(bases[0]) : new TemperatureBlend.Blend(bases, weights);
                }
                return new ClimateCellsPayload(reset, spacing, keys, blends);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
