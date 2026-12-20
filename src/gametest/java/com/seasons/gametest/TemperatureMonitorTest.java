package com.seasons.gametest;

import com.mojang.blaze3d.platform.InputConstants;
import com.seasons.client.TemperatureMonitor;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/**
 * Opens a world, toggles the temperature monitor with its key, and screenshots it in each season.
 * Run with ./gradlew runClientGameTest.
 */
public class TemperatureMonitorTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(100); // let chunks load and render

            world.getServer().runCommand("time set 6000");
            world.getServer().runCommand("season set spring");
            context.waitTicks(20);

            context.getInput().pressKey(InputConstants.KEY_J);
            context.waitTicks(20);
            if (!context.computeOnClient(c -> TemperatureMonitor.isVisible())) {
                throw new AssertionError("Monitor did not open after pressing J");
            }
            context.takeScreenshot("monitor-spring");

            world.getServer().runCommand("season set autumn");
            world.getServer().runCommand("season skip 4");
            context.waitTicks(60); // allow chunk recolor
            context.takeScreenshot("monitor-autumn");

            world.getServer().runCommand("season set winter");
            world.getServer().runCommand("season skip 4");
            world.getServer().runCommand("weather rain");
            context.waitTicks(60);
            context.takeScreenshot("monitor-winter");

            world.getServer().runCommand("season set summer");
            world.getServer().runCommand("season skip 4");
            world.getServer().runCommand("weather clear");
            context.waitTicks(60);
            context.takeScreenshot("monitor-summer");

            context.getInput().pressKey(InputConstants.KEY_J);
            context.waitTicks(5);
            if (context.computeOnClient(c -> TemperatureMonitor.isVisible())) {
                throw new AssertionError("Monitor did not close after pressing J again");
            }
            context.takeScreenshot("monitor-hidden");
        }
    }
}
