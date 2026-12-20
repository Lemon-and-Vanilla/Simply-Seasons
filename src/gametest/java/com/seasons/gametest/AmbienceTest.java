package com.seasons.gametest;

import com.seasons.client.SeasonAmbience;
import com.seasons.client.SeasonColors;
import com.seasons.client.SeasonParticles;
import com.seasons.config.SeasonsConfig;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.saveddata.WeatherData;

import java.util.function.IntSupplier;

/**
 * What the seasons look and sound like beyond snow and leaves: patchy winter grass, weather that
 * suits the season, blizzard wind, crickets, fireflies and falling leaves. The seasons shouldn't
 * do anything to the player.
 */
public class AmbienceTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        Fast.disable();
        grassShades();

        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("gamerule max_block_modifications 10000000");
            server.runCommand("weather clear");
            server.runCommand("difficulty peaceful");
            int ground = context.computeOnClient(c -> c.player.blockPosition().getY());

            check(!server.computeOnServer(s -> SeasonsConfig.get().enablePlayerTemperature), "Effects on players are on by default");
            winterGrass(context, server, ground);
            weather(context, server);
            blizzard(context, server, ground);
            summerNight(context, server);
            autumnLeaves(context, server, ground);
        }

        // The same grass on real hills and in real biomes.
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(s -> s.setSeed("3")).create()) {
            TestServerContext server = world.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("weather clear");
            date(server, 6000, "winter", 4);
            BlockPos spot = server.computeOnServer(s -> {
                var found = s.overworld().findClosestBiome3d(b -> b.is(net.minecraft.world.level.biome.Biomes.PLAINS), new BlockPos(0, 64, 0), 3000, 32, 64);
                return found == null ? new BlockPos(0, 64, 0) : found.getFirst();
            });
            server.runCommand("tp @p " + spot.getX() + " 95 " + spot.getZ() + " 45 35");
            context.waitTicks(400);
            context.takeScreenshot("winter-hills");
            server.runCommand("season set spring");
            server.runCommand("season skip 4");
            context.waitTicks(200);
            context.takeScreenshot("spring-hills");
        }
    }

    /** {@code time set} also sets the day, so the season has to come after it. */
    private static void date(TestServerContext server, int time, String season, int day) {
        server.runCommand("time set " + time);
        server.runCommand("season set " + season);
        if (day > 0) server.runCommand("season skip " + day);
    }

    // ------------------------------------------------------------ grass

    /** 0 straw, 1 dead brown, 2 dull green, 3 in between. */
    private static int shade(int rgb) {
        int r = rgb >> 16 & 0xFF, g = rgb >> 8 & 0xFF, b = rgb & 0xFF;
        if (r - g < 10) return 2;
        if (r < 0x98) return 1;
        return r >= 0xA8 ? 0 : 3;
    }

    private static void grassShades() {
        int[] n = new int[4];
        for (int x = -300; x < 300; x++) {
            for (int z = -300; z < 300; z++) n[shade(SeasonColors.winterGrassForTests(x, z))]++;
        }
        int total = n[0] + n[1] + n[2] + n[3];
        System.out.printf("[SeasonsTest] ambience: winter grass straw %d%%, brown %d%%, green %d%%, in between %d%%%n",
                n[0] * 100 / total, n[1] * 100 / total, n[2] * 100 / total, n[3] * 100 / total);
        check(n[0] > total * 0.3, "Winter grass isn't mostly straw");
        check(n[1] > total * 0.08 && n[2] > total * 0.08, "Winter grass is missing brown or green patches");
    }

    private static void winterGrass(ClientGameTestContext context, TestServerContext server, int ground) {
        date(server, 6000, "winter", 4);
        server.runCommand("gamemode spectator @a");
        server.runCommand("tp @p 0.5 " + (ground + 12) + " 0.5 0 40");
        context.waitTicks(200);
        int[] n = context.computeOnClient(c -> {
            int[] bins = new int[4];
            for (int x = -80; x < 80; x++) {
                for (int z = -80; z < 80; z++) bins[shade(BiomeColors.getAverageGrassColor(c.level, new BlockPos(x, ground, z)))]++;
            }
            return bins;
        });
        System.out.printf("[SeasonsTest] ambience: in the world, blended: straw %d, brown %d, green %d, in between %d%n", n[0], n[1], n[2], n[3]);
        int total = n[0] + n[1] + n[2] + n[3];
        check(n[1] > total * 0.04 && n[2] > total * 0.04, "Biome blending smears the winter grass patches away");
        context.takeScreenshot("winter-grass-above");
        server.runCommand("fill 4 " + ground + " 6 10 " + ground + " 12 minecraft:short_grass");
        server.runCommand("tp @p 0.5 " + ground + " 0.5 -20 15");
        context.waitTicks(60);
        context.takeScreenshot("winter-grass-near");
        server.runCommand("fill 4 " + ground + " 6 10 " + ground + " 12 minecraft:air");
        server.runCommand("season set summer");
        server.runCommand("season skip 4");
        context.waitTicks(60);
        int[] summer = context.computeOnClient(c -> {
            int[] bins = new int[1];
            int first = BiomeColors.getAverageGrassColor(c.level, new BlockPos(0, ground, 0));
            for (int x = -40; x < 40; x += 3) if (BiomeColors.getAverageGrassColor(c.level, new BlockPos(x, ground, x)) != first) bins[0]++;
            return bins;
        });
        check(summer[0] == 0, "Summer grass is patchy");
    }

    // ------------------------------------------------------------ weather

    /** The wait for rain passes faster in spring and slower in summer, and the game still switches it on. */
    private static void weather(ClientGameTestContext context, TestServerContext server) {
        date(server, 6000, "spring", 4);
        float spring = rainPace(context, server);
        date(server, 6000, "summer", 4);
        float summer = rainPace(context, server);
        System.out.printf("[SeasonsTest] ambience: rain countdown runs at %.2f in spring, %.2f in summer%n", spring, summer);
        check(Math.abs(spring - 2.6f) < 0.4f, "Spring's dry spells don't pass at 2.6x: " + spring);
        check(Math.abs(summer - 0.75f) < 0.2f, "Summer's dry spells don't pass at 0.75x: " + summer);
        server.computeOnServer(s -> {
            s.overworld().getWeatherData().setRainTime(60);
            return null;
        });
        server.runCommand("gamerule advance_weather true");
        context.waitTicks(140);
        check(server.computeOnServer(s -> s.overworld().getWeatherData().isRaining()), "The rain never came");
        server.runCommand("gamerule advance_weather false");
        server.runCommand("weather clear");
        context.waitTicks(120);
    }

    private static float rainPace(ClientGameTestContext context, TestServerContext server) {
        long[] before = server.computeOnServer(s -> {
            WeatherData weather = s.overworld().getWeatherData();
            weather.setClearWeatherTime(0);
            weather.setRaining(false);
            weather.setThundering(false);
            weather.setRainTime(20000);
            weather.setThunderTime(20000);
            return new long[]{s.overworld().getGameTime(), 20000};
        });
        server.runCommand("gamerule advance_weather true");
        context.waitTicks(400);
        long[] after = server.computeOnServer(s -> new long[]{s.overworld().getGameTime(), s.overworld().getWeatherData().getRainTime()});
        server.runCommand("gamerule advance_weather false");
        return (before[1] - after[1]) / (float) (after[0] - before[0]);
    }

    // ------------------------------------------------------------ sounds and particles

    private static void blizzard(ClientGameTestContext context, TestServerContext server, int ground) {
        date(server, 6000, "winter", 4);
        server.runCommand("gamemode survival @a");
        server.runCommand("tp @p 0.5 " + ground + " 0.5 0 0");
        server.runCommand("weather thunder");
        context.waitTicks(400);
        float outside = wind(context), open = context.computeOnClient(c -> SeasonAmbience.outdoorsForTests());
        int frozen = context.computeOnClient(c -> c.player.getTicksFrozen());
        // A closed stone room around the player.
        server.runCommand("fill -4 " + (ground - 1) + " -4 4 " + (ground + 5) + " 4 minecraft:stone hollow");
        server.runCommand("tp @p 0.5 " + ground + " 0.5 0 0");
        context.waitTicks(200);
        float inside = wind(context), closed = context.computeOnClient(c -> SeasonAmbience.outdoorsForTests());
        server.runCommand("fill -4 " + ground + " -4 4 " + (ground + 5) + " 4 minecraft:air");
        server.runCommand("fill -4 " + (ground - 1) + " -4 4 " + (ground - 1) + " 4 minecraft:grass_block");
        System.out.printf("[SeasonsTest] ambience: blizzard wind %.3f outside (open %.2f), %.3f in a room (open %.2f), %d gusts%n",
                outside, open, inside, closed, SeasonAmbience.gusts);
        check(outside > 0.2f, "No wind in a blizzard: " + outside);
        check(inside > 0.01f && inside < outside * 0.4f, "The wind isn't muffled indoors: " + inside);
        check(frozen == 0, "The cold froze the player: " + frozen);
        server.runCommand("weather clear");
        context.waitTicks(400);
        float after = wind(context);
        check(after == 0f, "The wind keeps blowing after the blizzard: " + after);
        // Breezes come every 20 to 65 seconds.
        int breezes = SeasonAmbience.breezes;
        context.waitTicks(1400);
        System.out.printf("[SeasonsTest] ambience: %d breezes in 70 s of winter%n", SeasonAmbience.breezes - breezes);
        check(SeasonAmbience.breezes > breezes, "No breeze in the cold");
    }

    private static float wind(ClientGameTestContext context) {
        return context.computeOnClient(c -> SeasonAmbience.windForTests());
    }

    private static void summerNight(ClientGameTestContext context, TestServerContext server) {
        date(server, 16000, "summer", 4);
        int[] night = count(context, 1000);
        context.takeScreenshot("summer-night");
        date(server, 6000, "summer", 4);
        int[] day = count(context, 400);
        date(server, 16000, "winter", 4);
        int[] winter = count(context, 400);
        System.out.printf("[SeasonsTest] ambience: crickets/fireflies on a summer night %d/%d, day %d/%d, winter night %d/%d%n",
                night[0], night[1], day[0], day[1], winter[0], winter[1]);
        check(night[0] >= 3 && night[1] >= 10, "No crickets or fireflies on a summer night");
        check(day[0] + day[1] + winter[0] + winter[1] == 0, "Crickets or fireflies out of season");
    }

    private static int[] count(ClientGameTestContext context, int ticks) {
        context.waitTicks(20);
        int crickets = SeasonAmbience.crickets, flies = SeasonParticles.fireflies;
        context.waitTicks(ticks);
        return new int[]{SeasonAmbience.crickets - crickets, SeasonParticles.fireflies - flies};
    }

    private static void autumnLeaves(ClientGameTestContext context, TestServerContext server, int ground) {
        date(server, 6000, "autumn", 4);
        server.runCommand("fill -12 " + (ground + 6) + " 4 12 " + (ground + 8) + " 20 minecraft:oak_leaves[persistent=true]");
        server.runCommand("tp @p 0.5 " + ground + " 0.5 0 -10");
        context.waitTicks(40);
        int autumn = counted(context, () -> SeasonParticles.leaves);
        context.takeScreenshot("falling-leaves");
        date(server, 6000, "summer", 4);
        context.waitTicks(40);
        int summer = counted(context, () -> SeasonParticles.leaves);
        System.out.printf("[SeasonsTest] ambience: leaves let go in 20 s: autumn %d, summer %d%n", autumn, summer);
        check(autumn >= 15, "Leaves aren't falling in autumn: " + autumn);
        check(summer == 0, "Leaves are falling in summer: " + summer);
    }

    private static int counted(ClientGameTestContext context, IntSupplier counter) {
        int before = counter.getAsInt();
        context.waitTicks(400);
        return counter.getAsInt() - before;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
