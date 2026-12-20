package com.seasons;

import com.mojang.serialization.Codec;
import com.seasons.world.BuriedPlants;
import com.seasons.world.SnowCatchUp;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;

import java.util.Map;
import java.util.function.Supplier;

/**
 * Worlds and settings from before the mod was named Simply Seasons, when its ID was "seasons": they
 * carry over the first time they're used. The old files are left where they were, as a backup.
 */
public final class Legacy {
    private Legacy() {}

    public static final String OLD_ID = "seasons";

    private static final AttachmentType<Map<Long, net.minecraft.world.level.block.state.BlockState>> BURIED_PLANTS =
            AttachmentRegistry.create(Identifier.fromNamespaceAndPath(OLD_ID, "buried_plants"), b -> b.persistent(BuriedPlants.CODEC));
    private static final AttachmentType<Long> SNOW_STAMP =
            AttachmentRegistry.create(Identifier.fromNamespaceAndPath(OLD_ID, "snow_stamp"), b -> b.persistent(Codec.LONG));

    /** Before anything else looks at a loaded chunk, moves what it saved under the old ID over to the new one. */
    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> moveOver(chunk));
    }

    private static void moveOver(LevelChunk chunk) {
        var plants = chunk.removeAttached(BURIED_PLANTS);
        Long stamp = chunk.removeAttached(SNOW_STAMP);
        if (plants == null && stamp == null) return;
        if (plants != null && !chunk.hasAttached(BuriedPlants.TYPE)) chunk.setAttached(BuriedPlants.TYPE, plants);
        if (stamp != null && !chunk.hasAttached(SnowCatchUp.STAMP)) chunk.setAttached(SnowCatchUp.STAMP, stamp);
        chunk.markUnsaved();
    }

    /** The saved data, or a copy of what was saved under the old ID if there's none yet. */
    public static <T extends SavedData> T savedData(SavedDataStorage storage, SavedDataType<T> type, Codec<T> codec) {
        T data = storage.get(type);
        if (data != null) return data;
        SavedDataType<T> old = new SavedDataType<>(Identifier.fromNamespaceAndPath(OLD_ID, type.id().getPath()),
                constructor(type), codec, null);
        T before = storage.get(old);
        if (before == null) return storage.computeIfAbsent(type);
        // A copy, so the old file is never written to again.
        T copy = codec.encodeStart(NbtOps.INSTANCE, before).flatMap(tag -> codec.parse(NbtOps.INSTANCE, tag)).getOrThrow();
        storage.set(type, copy);
        copy.setDirty();
        SeasonsMod.LOGGER.info("Carried over {} from before Simply Seasons was renamed", type.id().getPath());
        return copy;
    }

    private static <T extends SavedData> Supplier<T> constructor(SavedDataType<T> type) {
        return type.constructor();
    }
}
