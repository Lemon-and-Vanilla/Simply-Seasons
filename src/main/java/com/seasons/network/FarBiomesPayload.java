package com.seasons.network;

import com.seasons.SeasonsMod;
import com.seasons.far.FarBiomes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.Arrays;

/** Server -> client: one tile of {@link FarBiomes}, the base temperature of the biome in each cell. */
public record FarBiomesPayload(ResourceKey<Level> dimension, long tile, float[] bases) implements CustomPacketPayload {
    public static final Type<FarBiomesPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "far_biomes"));

    /** A tile only has a few different temperatures, so those are listed once and each cell names one. */
    public static final StreamCodec<RegistryFriendlyByteBuf, FarBiomesPayload> CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeResourceKey(p.dimension);
                buf.writeLong(p.tile);
                float[] palette = new float[p.bases.length];
                byte[] cells = new byte[p.bases.length];
                int n = 0;
                for (int i = 0; i < cells.length; i++) {
                    int j = 0;
                    while (j < n && palette[j] != p.bases[i]) j++;
                    if (j == n) palette[n++] = p.bases[i];
                    cells[i] = (byte) j;
                }
                buf.writeVarInt(n);
                for (int j = 0; j < n; j++) buf.writeFloat(palette[j]);
                if (n > 1) buf.writeBytes(cells);
            },
            buf -> {
                ResourceKey<Level> dimension = buf.readResourceKey(Registries.DIMENSION);
                long tile = buf.readLong();
                float[] palette = new float[Math.max(1, Math.min(FarBiomes.CELLS, buf.readVarInt()))];
                for (int j = 0; j < palette.length; j++) palette[j] = buf.readFloat();
                float[] bases = new float[FarBiomes.CELLS];
                if (palette.length == 1) Arrays.fill(bases, palette[0]);
                else for (int i = 0; i < bases.length; i++) bases[i] = palette[buf.readUnsignedByte()];
                return new FarBiomesPayload(dimension, tile, bases);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
