package com.seasons.gametest;

import com.seasons.world.SeasonalWorldTicker;

/**
 * Fast-forwards the mod's seasonal changes (snowfall, melting, freezing, regrowth) in the tests:
 * they run {@link #SPEED} times per tick, so waits for storms and thaws are that much shorter.
 * Catch-up replays speed up to match, so live and replayed snow still agree.
 */
final class Fast {
    static final int SPEED = 8;

    private Fast() {}

    static void enable() {
        SeasonalWorldTicker.speedForTests = SPEED;
    }

    /** Back to normal speed: tests run in one game, so an earlier test may have left it on. */
    static void disable() {
        SeasonalWorldTicker.speedForTests = 1;
    }
}
