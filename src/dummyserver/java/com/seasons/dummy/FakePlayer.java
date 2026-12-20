package com.seasons.dummy;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.level.GameType;

import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * A player with no game behind it. The server treats it like any other (it loads and ticks chunks,
 * spawns mobs and is sent packets); the packets end up in memory here, where they're counted and
 * thrown away, so encoding, compression and the network itself aren't included in the timings.
 */
final class FakePlayer {
    final ServerPlayer player;
    private final Connection connection;
    private final EmbeddedChannel channel;
    /** Packets received since the last {@link #takeCounts}, by packet class. */
    private Map<String, Integer> counts = new TreeMap<>();
    private double x, z;

    FakePlayer(MinecraftServer server, int number, double x, double z, int viewDistance) {
        this.x = x;
        this.z = z;
        ServerLevel level = server.overworld();
        GameProfile profile = new GameProfile(UUID.nameUUIDFromBytes(("dummy" + number).getBytes()), "Dummy" + number);
        ClientInformation info = new ClientInformation("en_us", viewDistance, ChatVisiblity.FULL, true, 0,
                HumanoidArm.RIGHT, false, true, ParticleStatus.ALL);
        CommonListenerCookie cookie = new CommonListenerCookie(profile, 0, info, false,
                CommonListenerCookie.createInitial(profile, false).debugInfo());
        player = new ServerPlayer(server, level, profile, info);
        connection = new Connection(PacketFlow.SERVERBOUND);
        channel = new EmbeddedChannel(connection);
        server.getPlayerList().placeNewPlayer(connection, player, cookie);
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().flying = true;
        player.teleportTo(x, 150, z);
    }

    /** Flies {@code speed} blocks east, then does what a real connection does every tick. */
    void tick(double speed) {
        x += speed;
        player.snapTo(x, 150, z);
        connection.tick();
        player.level().getChunkSource().move(player);
        for (Object message; (message = channel.readOutbound()) != null; ) receive(message);
        // A real client answers each batch of chunks with how many it wants per tick.
        player.connection.chunkSender.onChunkBatchReceivedByClient(64f);
    }

    private void receive(Object message) {
        if (message instanceof BundlePacket<?> bundle) {
            for (Packet<?> packet : bundle.subPackets()) receive(packet);
            return;
        }
        if (message instanceof ClientboundKeepAlivePacket alive) {
            player.connection.handleKeepAlive(new ServerboundKeepAlivePacket(alive.getId()));
        }
        counts.merge(message.getClass().getSimpleName(), 1, Integer::sum);
    }

    void moveTo(double x, double z) {
        this.x = x;
        this.z = z;
    }

    Map<String, Integer> takeCounts() {
        Map<String, Integer> taken = counts;
        counts = new TreeMap<>();
        return taken;
    }
}
