package com.seasons.gametest;

import com.seasons.client.SeasonColors;
import com.seasons.season.Season;
import com.seasons.season.SeasonCalendar;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

/**
 * A new world starts in the middle of spring, and a world that's reopened keeps its own date.
 */
public class NewWorldTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        TestWorldSave save;
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(s -> s.setSeed("seasons-new-world")).create()) {
            save = world.getWorldSave();
            context.waitTicks(40);
            Object[] date = world.getServer().computeOnServer(s -> new Object[]{
                    SeasonCalendar.season(), SeasonCalendar.dayOfSeason(), SeasonCalendar.daysPerSeason(),
                    SeasonCalendar.yearProgress(), s.overworld().getGameTime()});
            double colors = context.computeOnClient(c -> SeasonColors.progressForTests());
            int grass = context.computeOnClient(c -> SeasonColors.tintGrass(0x91BD59, 0, 0));
            int leaves = context.computeOnClient(c -> SeasonColors.tintFoliage(0x77AB2F));
            System.out.printf("[SeasonsTest] new world: %s day %d/%d, year progress %.3f at game time %d; colors drawn at %.3f%n",
                    date[0], date[1], date[2], date[3], date[4], colors);
            System.out.printf("[SeasonsTest] new world: plains grass #91BD59 -> #%06X, oak leaves #77AB2F -> #%06X%n", grass, leaves);
            context.takeScreenshot("new-world-mid-spring");
            check(date[0] == Season.SPRING, "A new world didn't start in spring: " + date[0]);
            int days = (Integer) date[2];
            check((Integer) date[1] == days / 2 + 1, "A new world didn't start mid spring: day " + date[1] + "/" + days);

            // Move the date on, then reopen: the world keeps its date rather than going back to mid spring.
            world.getServer().runCommand("season set autumn");
            context.waitTicks(20);
        }
        try (TestSingleplayerContext world = save.open()) {
            context.waitTicks(40);
            Season season = world.getServer().computeOnServer(s -> SeasonCalendar.season());
            System.out.println("[SeasonsTest] new world reopened: " + season);
            check(season == Season.AUTUMN, "Reopening the world reset its date: " + season);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
