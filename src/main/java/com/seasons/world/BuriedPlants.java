package com.seasons.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.seasons.SeasonsMod;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.TallSeagrassBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Remembers which plant was at each spot when snow buried it, saved with the chunk. When the
 * snow melts in spring the same plant grows back in the same place, so meadows return the way
 * they were instead of being reshuffled. Also remembers the dirt under snowmelt mud, so it can
 * dry back out.
 */
public final class BuriedPlants {
    private record Entry(long pos, BlockState state) {
        static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.LONG.fieldOf("pos").forGetter(Entry::pos),
                BlockState.CODEC.fieldOf("state").forGetter(Entry::state)
        ).apply(i, Entry::new));
    }

    public static final Codec<Map<Long, BlockState>> CODEC = Entry.CODEC.listOf().xmap(
            list -> {
                Map<Long, BlockState> map = new HashMap<>();
                for (Entry e : list) map.put(e.pos(), e.state());
                return Map.copyOf(map);
            },
            map -> map.entrySet().stream().map(e -> new Entry(e.getKey(), e.getValue())).toList());

    public static final AttachmentType<Map<Long, BlockState>> TYPE = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "buried_plants"), b -> b.persistent(CODEC));

    private BuriedPlants() {}

    /** Forces class loading so the attachment type is registered during mod init. */
    public static void init() {}

    public static Map<Long, BlockState> get(LevelChunk chunk) {
        return chunk.getAttachedOrElse(TYPE, Map.of());
    }

    /** Applies several changes with one copy and one save-mark. */
    public static void edit(LevelChunk chunk, Consumer<Map<Long, BlockState>> changes) {
        Map<Long, BlockState> old = get(chunk);
        Map<Long, BlockState> map = new HashMap<>(old);
        changes.accept(map);
        if (map.equals(old)) return;
        if (map.isEmpty()) chunk.removeAttached(TYPE);
        else chunk.setAttached(TYPE, Map.copyOf(map));
        chunk.markUnsaved();
    }

    public static void remember(LevelChunk chunk, BlockPos pos, BlockState plant) {
        edit(chunk, m -> m.put(pos.asLong(), plant));
    }

    /** A random remembered spot in this chunk, or null. */
    public static Map.Entry<Long, BlockState> random(LevelChunk chunk, RandomSource random) {
        Map<Long, BlockState> map = get(chunk);
        if (map.isEmpty()) return null;
        Iterator<Map.Entry<Long, BlockState>> entries = map.entrySet().iterator();
        for (int skip = random.nextInt(map.size()); skip > 0; skip--) entries.next();
        return entries.next();
    }

    /**
     * Puts the remembered plant back if the spot is clear and it can grow there. Returns true if
     * the record should be dropped (restored, or the spot was built over and will never be clear).
     */
    public static boolean tryRestore(ServerLevel level, BlockPos pos, BlockState plant) {
        BlockState here = level.getBlockState(pos);
        if (plant.is(Blocks.FARMLAND)) return restoreFarmland(level, pos, plant, here);
        if (plant.is(Blocks.DIRT) || plant.is(Blocks.COARSE_DIRT)) {
            // Snowmelt mud dries back out once it's warm (the caller checks) and not raining on it.
            if (!here.is(Blocks.MUD)) return true;
            if (level.isRainingAt(pos.above())) return false;
            level.setBlockAndUpdate(pos, plant);
            return true;
        }
        if (plant.is(Blocks.SEAGRASS)) {
            // Frozen into the ice: wait for the thaw, then grow back in the water.
            if (here.is(Blocks.ICE)) return false;
            if (here.is(Blocks.WATER) && level.getFluidState(pos).isSource() && plant.canSurvive(level, pos)) {
                level.setBlockAndUpdate(pos, plant);
            }
            return true;
        }
        if (plant.is(Blocks.TALL_SEAGRASS)) {
            // The top half was frozen into the ice and the bottom half left as short seagrass.
            if (here.is(Blocks.ICE)) return false;
            BlockState below = level.getBlockState(pos.below());
            boolean bottom = below.is(Blocks.SEAGRASS) || (below.is(Blocks.WATER) && level.getFluidState(pos.below()).isSource());
            if (here.is(Blocks.WATER) && level.getFluidState(pos).isSource() && bottom) {
                level.setBlock(pos.below(), Blocks.TALL_SEAGRASS.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlockAndUpdate(pos, Blocks.TALL_SEAGRASS.defaultBlockState()
                        .setValue(TallSeagrassBlock.HALF, DoubleBlockHalf.UPPER));
            }
            return true;
        }
        if (here.isAir()) {
            // Crops need their farmland back first (it may have dried out to dirt meanwhile).
            if (!plant.canSurvive(level, pos) && needsFarmland(plant)) {
                BlockState below = level.getBlockState(pos.below());
                if (below.is(Blocks.DIRT) || below.is(Blocks.GRASS_BLOCK)) level.setBlockAndUpdate(pos.below(), Blocks.FARMLAND.defaultBlockState());
            }
            if (!plant.canSurvive(level, pos)) return true;
            if (plant.getBlock() instanceof DoublePlantBlock) {
                if (!level.getBlockState(pos.above()).isAir()) return false;
                DoublePlantBlock.placeAt(level, plant, pos, Block.UPDATE_ALL);
            } else {
                level.setBlockAndUpdate(pos, plant);
            }
            return true;
        }
        // Still under snow: keep waiting. Anything else (a player's block, another plant): give up.
        return !here.is(Blocks.SNOW);
    }

    /** Farmland that snow covered (now dirt, or grass that spread onto it) is tilled again once the snow is gone. */
    private static boolean restoreFarmland(ServerLevel level, BlockPos pos, BlockState farmland, BlockState here) {
        if (here.is(Blocks.FARMLAND)) return true;
        if (!here.is(Blocks.DIRT) && !here.is(Blocks.GRASS_BLOCK)) return true;
        if (level.getBlockState(pos.above()).is(Blocks.SNOW)) return false;
        if (farmland.canSurvive(level, pos)) level.setBlockAndUpdate(pos, farmland);
        return true;
    }

    private static boolean needsFarmland(BlockState plant) {
        return plant.is(BlockTags.CROPS) || plant.getBlock() instanceof CropBlock || plant.getBlock() instanceof StemBlock;
    }
}
