package com.seasons.gametest;

import com.seasons.config.SeasonsConfig;
import com.seasons.far.SnowForecast;
import com.seasons.network.FarWeatherPayload;
import com.seasons.season.DayLength;
import com.seasons.season.SeasonCalendar;
import com.seasons.season.WeatherHistory;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClocks;

import java.util.ArrayList;
import java.util.List;

/**
 * Longer summer days and shorter winter days, and the weather log that has to keep up with a clock
 * that changes speed:
 * <ul>
 *   <li>A whole simulated year: day and night lengths, full days of 24000 ticks, midnight never
 *       stepped over, a short log, and a log that gives back the right date for every moment.</li>
 *   <li>Logs saved by older versions still load.</li>
 *   <li>In the running game: the player's clock keeps up with the server's, a speed set by hand is
 *       left alone until sunrise or sunset, jumps in time correct the speed, and closing the world
 *       or switching the setting off puts it back to 1.</li>
 * </ul>
 */
public class DayLengthTest implements FabricClientGameTest {
    private static final long DAY = SeasonCalendar.TICKS_PER_DAY;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        Fast.disable();
        SeasonsConfig cfg = SeasonsConfig.get();
        float strength = cfg.seasonalDayLength;
        check(strength == 1f, "Day length isn't on by default: " + strength);
        TestWorldSave save;
        try {
            try (TestSingleplayerContext world = context.worldBuilder().create()) {
                save = world.getWorldSave();
                TestServerContext server = world.getServer();
                context.waitTicks(40);
                server.runCommand("gamerule advance_time true"); // test worlds start with it off
                server.runCommand("gamerule advance_weather false");
                server.runCommand("weather clear");
                for (float s : new float[]{1f, 2f}) {
                    cfg.seasonalDayLength = s;
                    String problem = server.computeOnServer(srv -> year(srv, s));
                    check(problem == null, problem);
                }
                cfg.seasonalDayLength = 1f;
                check(server.computeOnServer(s -> oldLog()), "A log saved by an older version didn't load");

                check(server.computeOnServer(DayLengthTest::sentLog), "The log changed on its way to a player");

                // Mid-summer and mid-winter, day and night, in the running game.
                at(context, server, "summer", 2000, 0.8f);
                running(context, server, "summer day", 0.8f);
                at(context, server, "summer", 14000, 4f / 3f);
                running(context, server, "summer night", 4f / 3f);
                at(context, server, "winter", 2000, 1.25f);
                running(context, server, "winter day", 1.25f);
                at(context, server, "winter", 14000, 5f / 6f);
                running(context, server, "winter night", 5f / 6f);

                // Sunset itself.
                at(context, server, "winter", 11900, 1.25f);
                context.waitTicks(120);
                near(rate(server), 5f / 6f, "after sunset");

                // A speed set by hand stays until sunrise or sunset.
                at(context, server, "winter", 11500, 1.25f);
                server.runCommand("time rate 3");
                context.waitTicks(40);
                near(rate(server), 3f, "set by hand");
                context.waitTicks(150);
                near(rate(server), 5f / 6f, "after sunset, having been set by hand");

                // Waking up jumps to the next sunrise.
                server.runOnServer(s -> s.clockManager().setTotalTicks(s.registryAccess().getOrThrow(WorldClocks.OVERWORLD),
                        (s.overworld().getOverworldClockTime() / DAY + 1) * DAY));
                context.waitTicks(5);
                check(rate(server) > 1.2f, "Still the night's speed after waking up: " + rate(server));

                // Switched off and on again.
                cfg.seasonalDayLength = 0f;
                context.waitTicks(5);
                near(rate(server), 1f, "switched off");
                cfg.seasonalDayLength = 1f;
                context.waitTicks(5);
                check(rate(server) > 1.2f, "Didn't come back on: " + rate(server));

                // A stopped clock.
                server.runCommand("gamerule advance_time false");
                context.waitTicks(5);
                int before = server.computeOnServer(s -> WeatherHistory.get(s).version());
                context.waitTicks(60);
                check(server.computeOnServer(s -> WeatherHistory.get(s).version()) == before, "The log grows while the clock is stopped");
                check(server.computeOnServer(s -> DayLength.clockSpeed(s.overworld())) == 0f, "A stopped clock has a speed");
                server.runCommand("gamerule advance_time true");
                context.waitTicks(5);
                check(rate(server) > 1.2f, "Before closing the world: " + rate(server));
            }
            // Closing the world put the speed back. With the setting off nothing else does.
            cfg.seasonalDayLength = 0f;
            try (TestSingleplayerContext world = save.open()) {
                context.waitTicks(20);
                near(rate(world.getServer()), 1f, "after reopening the world with the setting off");
            }
            cfg.seasonalDayLength = 1f;
            try (TestSingleplayerContext world = save.open()) {
                context.waitTicks(20);
                check(rate(world.getServer()) > 1.2f, "After reopening the world: " + rate(world.getServer()));
            }
        } finally {
            cfg.seasonalDayLength = strength;
        }
    }

    /** Runs the clock through a year on the spot and checks it at every tick. Returns what's wrong, or null. */
    private static String year(MinecraftServer server, float strength) {
        ServerLevel level = server.overworld();
        ServerClockManager clocks = server.clockManager();
        clocks.setTotalTicks(server.registryAccess().getOrThrow(WorldClocks.OVERWORLD), 10 * DAY);
        SeasonCalendar.update(level.getOverworldClockTime());
        long start = SeasonCalendar.calendarTime(), yearTicks = SeasonCalendar.yearTicks();
        WeatherHistory log = new WeatherHistory();
        List<Long> dates = new ArrayList<>();
        int midnights = 0, days = 0, dayTicks = 0, nightTicks = 0;
        long dayStart = 0;
        float longest = 0, shortest = 1;
        long tick = 0;
        for (; SeasonCalendar.calendarTime() < start + yearTicks; tick++) {
            long now = SeasonCalendar.calendarTime();
            DayLength.tick(level);
            log.record(tick, now, DayLength.clockSpeed(level), false, false, Long.MAX_VALUE / 4);
            dates.add(now);
            long time = Math.floorMod(now, DAY);
            if (time == 18000 && Math.floorMod(dates.get(Math.max(0, dates.size() - 2)), DAY) != 18000) midnights++;
            if (time < DAY / 2) dayTicks++;
            else nightTicks++;
            clocks.tick();
            if (tick > 2 * yearTicks) return "The clock isn't moving";
            SeasonCalendar.update(level.getOverworldClockTime());
            if (Math.floorDiv(SeasonCalendar.calendarTime(), DAY) != Math.floorDiv(now, DAY)) {
                long length = tick + 1 - dayStart;
                if (Math.abs(length - DAY) > 10) return "Day " + days + " took " + length + " ticks";
                float share = dayTicks / (float) (dayTicks + nightTicks);
                longest = Math.max(longest, share);
                shortest = Math.min(shortest, share);
                dayStart = tick + 1;
                dayTicks = nightTicks = 0;
                days++;
            }
        }
        // Every moment read back from the log.
        List<WeatherHistory.Segment> segments = log.segmentsFrom(0);
        long worst = 0;
        int i = 0;
        for (int t = 0; t < dates.size(); t++) {
            while (i + 1 < segments.size() && segments.get(i + 1).start() <= t) i++;
            worst = Math.max(worst, Math.abs(segments.get(i).calendarAt(t) - dates.get(t)));
        }
        long covered = 0;
        for (WeatherHistory.Step step : log.steps(0, tick, 1000)) covered += step.length();
        System.out.printf("[SeasonsTest] day length x%.0f: a year took %d ticks (%d days), day from %.1f to %.1f min, %d midnights, log %d entries, worst date %d off%n",
                strength, tick, days, shortest * 20, longest * 20, midnights, segments.size(), worst);
        float summer = 0.5f + 0.125f * strength, winter = 0.5f - 0.1f * strength;
        if (Math.abs(longest - summer) > 0.005f) return "The longest day is " + longest + " of a full day, not " + summer;
        if (Math.abs(shortest - winter) > 0.005f) return "The shortest day is " + shortest + " of a full day, not " + winter;
        if (midnights != days) return "Midnight came " + midnights + " times in " + days + " days";
        if (segments.size() > days * 4 + 2) return "The log has " + segments.size() + " entries for " + days + " days";
        if (worst > 1) return "The log is " + worst + " ticks off";
        if (covered != tick) return "The log covers " + covered + " ticks of " + tick;
        return null;
    }

    /** Rates used to be saved as whole numbers. New ones have to survive being saved, too. */
    private static boolean oldLog() {
        CompoundTag old = new CompoundTag();
        old.putLong("start", 500);
        old.putLong("calendar", 9000);
        old.putInt("rate", 1);
        old.putBoolean("raining", true);
        WeatherHistory.Segment read = WeatherHistory.Segment.CODEC.parse(NbtOps.INSTANCE, old).getOrThrow();
        WeatherHistory.Segment slow = new WeatherHistory.Segment(500, 9000, 0.8f, false, false);
        var saved = WeatherHistory.Segment.CODEC.encodeStart(NbtOps.INSTANCE, slow).getOrThrow();
        return read.equals(new WeatherHistory.Segment(500, 9000, 1f, true, false)) && read.calendarAt(600) == 9100
                && WeatherHistory.Segment.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow().equals(slow);
    }

    /** The log as it's sent to players who draw far terrain. */
    private static boolean sentLog(MinecraftServer server) {
        FarWeatherPayload sent = new FarWeatherPayload(SnowForecast.Rates.current(),
                List.of(new WeatherHistory.Segment(500, 9000, 0.8f, false, false), new WeatherHistory.Segment(900, 9320, 4f / 3f, true, true)));
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess());
        FarWeatherPayload.CODEC.encode(buf, sent);
        return FarWeatherPayload.CODEC.decode(buf).equals(sent) && buf.readableBytes() == 0;
    }

    /** {@code time set} also sets the day, so the season has to come after it. */
    private static void at(ClientGameTestContext context, TestServerContext server, String season, int time, float speed) {
        server.runCommand("time set " + time);
        server.runCommand("season set " + season);
        server.runCommand("season skip 4");
        context.waitTicks(10);
        near(rate(server), speed, season + " at " + time);
    }

    /** Lets the game run: the clock moves at that speed for the player too, and the log doesn't grow. */
    private static void running(ClientGameTestContext context, TestServerContext server, String when, float speed) {
        int log = server.computeOnServer(s -> WeatherHistory.get(s).version());
        long[] before = server.computeOnServer(s -> new long[]{s.overworld().getGameTime(), s.overworld().getOverworldClockTime()});
        context.waitTicks(400);
        long[] after = server.computeOnServer(s -> new long[]{s.overworld().getGameTime(), s.overworld().getOverworldClockTime()});
        long client = context.computeOnClient(c -> c.level.getOverworldClockTime());
        int grown = server.computeOnServer(s -> WeatherHistory.get(s).version()) - log;
        double measured = (after[1] - before[1]) / (double) (after[0] - before[0]);
        System.out.printf("[SeasonsTest] day length, %s: clock at %.3fx, player's clock %d off, %d log entries in %d ticks%n",
                when, measured, client - after[1], grown, after[0] - before[0]);
        check(Math.abs(measured - speed) < 0.01, when + ": the clock ran at " + measured + "x, not " + speed);
        check(Math.abs(client - after[1]) <= 3, when + ": the player's clock is " + (client - after[1]) + " ticks off");
        check(grown == 0, when + ": the log grew by " + grown);
    }

    private static float rate(TestServerContext server) {
        return server.computeOnServer(s -> s.clockManager().getInstance(s.registryAccess().getOrThrow(WorldClocks.OVERWORLD)).rate());
    }

    private static void near(float actual, float expected, String when) {
        // A few days either side of mid-season, the speeds differ a little from the mid-season ones.
        check(Math.abs(actual - expected) < 0.02f, "Clock speed " + when + ": " + actual + ", expected " + expected);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
