package com.seasons.client;

import com.seasons.config.SeasonsConfig;
import com.seasons.season.SeasonCalendar;
import com.seasons.world.Temperature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ColorParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.ParticleUtils;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Autumn leaves drifting down from the trees that drop them, and fireflies on summer nights. Both
 * are particles the game already has, so its Particles setting thins them out too.
 */
public final class SeasonParticles {
    private static final int LEAF_RADIUS = 16, FIREFLY_RADIUS = 20;
    /** Columns tried per tick. Most aren't under a tree. */
    private static final int LEAF_TRIES = 3;
    private static final float LEAF_CHANCE = 0.15f, FIREFLY_CHANCE = 0.1f;
    /** How far down into a canopy to look for its lowest leaves. */
    private static final int CANOPY = 16;

    /** For the tests: how many leaves and fireflies have been let go. */
    public static int leaves, fireflies;

    private SeasonParticles() {}

    static void tick(Minecraft client) {
        ClientLevel level = client.level;
        if (level == null || client.player == null || client.isPaused()) return;
        if (!SeasonCalendar.isActive() || !Temperature.hasSeasons(level)) return;
        RandomSource random = level.getRandom();
        BlockPos eye = BlockPos.containing(client.player.getEyePosition());
        if (SeasonsConfig.get().fallingLeafParticles) {
            float falling = leafFall(SeasonCalendar.yearProgress());
            for (int i = 0; i < LEAF_TRIES && falling > 0f; i++) {
                if (random.nextFloat() < falling * LEAF_CHANCE) dropLeaf(level, near(eye, LEAF_RADIUS, random), random);
            }
        }
        if (SeasonsConfig.get().summerFireflies && random.nextFloat() < FIREFLY_CHANCE) {
            BlockPos at = near(eye, FIREFLY_RADIUS, random);
            if (random.nextFloat() < SeasonAmbience.summerNight(level, at)) addFirefly(level, at, eye, random);
        }
    }

    /** How fast leaves come down through the year, 0 to 1: from the first color until the trees are brown. */
    private static float leafFall(double progress) {
        if (progress < 0.5 || progress > 0.9) return 0f;
        return (float) Math.min(1, Math.min((progress - 0.5) / 0.12, (0.9 - progress) / 0.12));
    }

    private static BlockPos near(BlockPos center, int radius, RandomSource random) {
        return center.offset(random.nextInt(2 * radius + 1) - radius, 0, random.nextInt(2 * radius + 1) - radius);
    }

    /** Lets one leaf go from the bottom of the canopy in this column, if there is one. */
    private static void dropLeaf(ClientLevel level, BlockPos column, RandomSource random) {
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, column.getX(), column.getZ()) - 1;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(column.getX(), top, column.getZ());
        BlockPos lowest = null;
        for (int i = 0; i < CANOPY; i++, m.setY(m.getY() - 1)) {
            BlockState state = level.getBlockState(m);
            if (i == 0 && state.is(Blocks.SNOW)) continue;
            if (state.is(Blocks.OAK_LEAVES) || state.is(Blocks.BIRCH_LEAVES) || state.is(Blocks.DARK_OAK_LEAVES)) {
                lowest = m.immutable();
            } else {
                if (lowest == null || !state.isAir()) return;
                break;
            }
        }
        if (lowest == null) return;
        // The leaf's own autumn color, without the white of any snow on it.
        int color = SnowyLeafTint.withoutSnow(level, level.getBlockState(lowest), lowest);
        ParticleUtils.spawnParticleBelow(level, lowest, random, ColorParticleOption.create(ParticleTypes.TINTED_LEAVES, 0xFF000000 | color));
        leaves++;
    }

    private static void addFirefly(ClientLevel level, BlockPos column, BlockPos eye, RandomSource random) {
        BlockPos ground = SeasonAmbience.surface(level, column.getX(), column.getZ());
        if (Math.abs(ground.getY() - eye.getY()) > 16 || !SeasonAmbience.grassy(level.getBlockState(ground.below()))) return;
        BlockPos at = ground.above(random.nextInt(3));
        if (!level.getBlockState(at).isAir() || level.getMaxLocalRawBrightness(at) > 13) return;
        level.addParticle(ParticleTypes.FIREFLY, at.getX() + random.nextDouble(), at.getY() + random.nextDouble(),
                at.getZ() + random.nextDouble(), 0, 0, 0);
        fireflies++;
    }
}
