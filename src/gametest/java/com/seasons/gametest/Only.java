package com.seasons.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.sounds.SoundSource;

/**
 * Runs only some of the tests: {@code ./gradlew runClientGameTest -Ptests=AutumnLeavesTest,MeltTest}
 * (simple class names). Without it, every test runs.
 */
final class Only {
    private Only() {}

    static boolean skip(Object test, ClientGameTestContext context) {
        // Nearly silent: the sounds still play, for the tests that check them.
        context.runOnClient(client -> client.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(0.01));
        String only = System.getProperty("seasons.tests", "").trim();
        if (only.isEmpty()) return false;
        String name = test.getClass().getSimpleName();
        for (String wanted : only.split(",")) {
            if (wanted.trim().equals(name)) return false;
        }
        System.out.println("[SeasonsTest] skipping " + name);
        return true;
    }
}
