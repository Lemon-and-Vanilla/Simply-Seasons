package com.seasons.world;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Answers climate questions the way vanilla would, without the seasons: while {@link #check} runs,
 * {@code BiomeMixin} leaves temperatures, the snow line and dry biomes alone on this thread.
 */
public final class VanillaClimate {
    private static final ThreadLocal<Boolean> ACTIVE = ThreadLocal.withInitial(() -> false);
    /** How many threads are inside {@link #check} right now. Almost always none, which is quick to tell. */
    private static final AtomicInteger ASKING = new AtomicInteger();

    private VanillaClimate() {}

    /** True while this thread is asking for vanilla answers. */
    public static boolean active() {
        return ASKING.get() != 0 && ACTIVE.get();
    }

    /** Runs {@code question} with the seasons switched off on this thread. */
    public static boolean check(BooleanSupplier question) {
        if (ACTIVE.get()) return question.getAsBoolean();
        ACTIVE.set(true);
        ASKING.incrementAndGet();
        try {
            return question.getAsBoolean();
        } finally {
            ASKING.decrementAndGet();
            ACTIVE.set(false);
        }
    }

    /** Would snow lie here without the seasons (snowy biomes, high mountain tops)? */
    public static boolean naturallySnowy(Biome biome, BlockPos pos, int seaLevel) {
        return check(() -> biome.hasPrecipitation() && biome.coldEnoughToSnow(pos, seaLevel));
    }

    /** Would vanilla's snowfall put snow on the air block at {@code pos} (at the surface of a snowy biome or high peak)? */
    public static boolean snowsOn(Biome biome, LevelReader level, BlockPos pos) {
        return check(() -> biome.shouldSnow(level, pos));
    }

    /** Would vanilla freeze the still water at {@code pos}? */
    public static boolean freezes(Biome biome, LevelReader level, BlockPos pos) {
        return check(() -> biome.shouldFreeze(level, pos, false));
    }

    /** Would water freeze here without the seasons (frozen rivers and oceans)? */
    public static boolean naturallyFrozen(Biome biome, BlockPos pos, int seaLevel) {
        return check(() -> biome.coldEnoughToSnow(pos, seaLevel));
    }
}
