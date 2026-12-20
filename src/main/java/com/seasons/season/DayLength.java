package com.seasons.season;

import com.seasons.config.SeasonsConfig;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * Long summer days and long winter nights. The world clock runs slower by day and faster by night
 * in summer, and the other way round in winter, with the game's own clock speed (the one
 * {@code /time rate} sets). Only the clock changes speed, not the game, and everything that goes by
 * the clock stays together: sun, light, beds, villagers and the seasons. A full day always takes
 * 24000 ticks, so seasons keep their length.
 */
public final class DayLength {
    /** Share of a full day the sun is up, at the middle of spring, summer, autumn and winter. */
    private static final float[] DAYLIGHT = {0.5f, 0.625f, 0.5f, 0.4f};
    private static final long HALF_DAY = SeasonCalendar.TICKS_PER_DAY / 2;
    /**
     * Around midnight the clock runs at normal speed for a moment: the game rolls for zombie sieges
     * at exactly 18000, which a fast clock could step over.
     */
    private static final int MIDNIGHT_FROM = 17990, MIDNIGHT_TO = 18000;

    /** The day or night the speed was last chosen for, and the speed we last set (0 if none). */
    private static long chosenFor = Long.MIN_VALUE;
    private static float applied;

    private DayLength() {}

    /** Once per overworld tick, after the calendar has been updated. */
    public static void tick(ServerLevel overworld) {
        MinecraftServer server = overworld.getServer();
        float strength = SeasonsConfig.get().seasonalDayLength;
        if (strength <= 0f) {
            release(server);
            return;
        }
        long time = SeasonCalendar.calendarTime();
        long half = Math.floorDiv(time, HALF_DAY);
        float wanted = speedAt(time, strength);
        // Within one day or night, a speed someone set with /time rate is left alone.
        if (half == chosenFor && (wanted == applied || clock(server).rate() != applied)) return;
        chosenFor = half;
        set(server, wanted);
    }

    /** Back to normal speed, if it's ours. Minecraft saves the speed, and it would outlast the mod. */
    public static void release(MinecraftServer server) {
        if (applied != 0f && clock(server).rate() == applied) set(server, 1f);
        chosenFor = Long.MIN_VALUE;
        applied = 0f;
    }

    /** How far the overworld clock moves each tick: 0 while it's stopped. */
    public static float clockSpeed(ServerLevel overworld) {
        if (!overworld.getGameRules().get(GameRules.ADVANCE_TIME)) return 0f;
        ServerClockManager.ServerClockInstance clock = clock(overworld.getServer());
        return clock.isPaused() ? 0f : clock.rate();
    }

    /** The clock speed at a calendar time. One choice per day, made for noon, so each day adds up to 24000 ticks. */
    private static float speedAt(long time, float strength) {
        long timeOfDay = Math.floorMod(time, SeasonCalendar.TICKS_PER_DAY);
        if (timeOfDay >= MIDNIGHT_FROM && timeOfDay <= MIDNIGHT_TO) return 1f;
        double noon = SeasonCalendar.progressAt(time - timeOfDay + HALF_DAY / 2);
        float daylight = 0.5f + (SeasonCalendar.throughTheYear(DAYLIGHT, noon) - 0.5f) * strength;
        return 0.5f / (timeOfDay < HALF_DAY ? daylight : 1f - daylight);
    }

    private static void set(MinecraftServer server, float speed) {
        applied = speed;
        // Tells every player too, so only when it changes.
        if (clock(server).rate() != speed) server.clockManager().setRate(overworldClock(server), speed);
    }

    private static ServerClockManager.ServerClockInstance clock(MinecraftServer server) {
        return server.clockManager().getInstance(overworldClock(server));
    }

    private static Holder<WorldClock> overworldClock(MinecraftServer server) {
        return server.registryAccess().getOrThrow(WorldClocks.OVERWORLD);
    }
}
