package com.seasons.network;

import com.seasons.SeasonsMod;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Client -> server: this player draws far terrain, and wants the weather log ({@link FarWeatherPayload})
 * and these tiles of the biome map ({@link FarBiomesPayload}). Players who don't never ask.
 */
public record FarRequestPayload(ResourceKey<Level> dimension, long[] tiles) implements CustomPacketPayload {
    /** Most tiles in one request. */
    public static final int MAX_TILES = 64;

    public static final Type<FarRequestPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "far_request"));

    public static final StreamCodec<RegistryFriendlyByteBuf, FarRequestPayload> CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeResourceKey(p.dimension);
                buf.writeVarInt(p.tiles.length);
                for (long tile : p.tiles) buf.writeLong(tile);
            },
            buf -> {
                ResourceKey<Level> dimension = buf.readResourceKey(Registries.DIMENSION);
                int n = buf.readVarInt();
                if (n < 0 || n > MAX_TILES) throw new DecoderException("Too many far terrain tiles: " + n);
                long[] tiles = new long[n];
                for (int i = 0; i < n; i++) tiles[i] = buf.readLong();
                return new FarRequestPayload(dimension, tiles);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
