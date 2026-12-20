package com.seasons.dummy;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Development only, never part of the mod: a dedicated server full of fake players that walks
 * through the seasons and prints how long its ticks take. See the README for how to run it.
 *
 * <p>Each step first changes something, then waits {@code settle} ticks (and, for the first, until
 * the world around the players has loaded), then times {@code measure} ticks.
 */
public final class DummyServer implements ModInitializer {
    private static final boolean SEASONS = FabricLoader.getInstance().isModLoaded("simplyseasons");
    private static final int PLAYERS = Integer.getInteger("dummy.players", 1);
    private static final int DISTANCE = Integer.getInteger("dummy.distance", 10);
    private static final int MEASURE = Integer.getInteger("dummy.measure", 600);
    private static final boolean STAY = Boolean.getBoolean("dummy.stay");
    private static final boolean MOBS = !"false".equals(System.getProperty("dummy.mobs"));
    /** Distant Horizons generates far terrain this many chunks around the first player during the steps. */
    private static final int PREGEN = Integer.getInteger("dummy.pregen", 0);
    /** Instead of timing, checks whether Distant Horizons' stored terrain follows the seasons. */
    private static final boolean FAR = Boolean.getBoolean("dummy.far");

    private record Step(String name, int settle, int fast, double speed, String... commands) {}

    private static final List<Step> STEPS = List.of(
            new Step("summer, clear", 100, 1, 0, "season set summer", "season skip 4", "weather clear"),
            new Step("winter storm", 200, 1, 0, "season set winter", "season skip 4", "weather rain"),
            new Step("winter storm, deep snow", 200, 16, 0),
            new Step("spring thaw", 200, 1, 0, "season set spring", "season skip 2", "weather clear"),
            // Everyone asks for the far terrain around them, as a player with Distant Horizons does on joining.
            new Step("far terrain asked for", 100, 1, 0),
            new Step("flying to new land", 100, 1, 0.5));

    private static final int FAR_AWAY = 4000;
    /** For the far terrain check, where {@code speed} is how far east the player stands instead. */
    private static final List<Step> FAR_STEPS = List.of(
            new Step("summer", 600, 16, 0, "season set summer", "season skip 4", "weather clear"),
            new Step("summer, saved", 300, 1, 0, "save-all"),
            new Step("winter", 600, 16, 0, "season set winter", "season skip 4", "weather rain"),
            new Step("winter, saved", 300, 1, 0, "save-all"),
            new Step("winter, player left", 900, 1, FAR_AWAY),
            new Step("summer, nobody near", 900, 1, FAR_AWAY, "season set summer", "season skip 4", "weather clear"),
            new Step("summer, player came back", 600, 1, 0),
            new Step("summer, back and saved", 300, 1, 0, "save-all"));

    private final List<FakePlayer> players = new ArrayList<>();
    private final List<Double> times = new ArrayList<>();
    private int step = -1, waited, loaded, unchanged;
    private boolean measuring, done;
    private long tickStart, caughtUpBefore;

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(this::start);
        // Start the clock before, and stop it after, what any other mod does in these events.
        Identifier first = Identifier.fromNamespaceAndPath("seasons-dummy", "first");
        Identifier last = Identifier.fromNamespaceAndPath("seasons-dummy", "last");
        ServerTickEvents.START_SERVER_TICK.addPhaseOrdering(first, Event.DEFAULT_PHASE);
        ServerTickEvents.END_SERVER_TICK.addPhaseOrdering(Event.DEFAULT_PHASE, last);
        ServerTickEvents.START_SERVER_TICK.register(first, server -> tickStart = System.nanoTime());
        ServerTickEvents.END_SERVER_TICK.register(last, this::tick);
    }

    private void start(MinecraftServer server) {
        server.getPlayerList().setViewDistance(DISTANCE);
        server.getPlayerList().setSimulationDistance(DISTANCE);
        command(server, "gamerule advance_time false");
        command(server, "gamerule advance_weather false");
        command(server, "time set 6000");
        if (!MOBS) command(server, "gamerule spawn_mobs false");
        try {
            if (SEASONS) SeasonsHooks.useDefaults(server);
            // Far enough apart that no two players share chunks: the worst case for a server.
            int apart = (DISTANCE * 2 + 8) * 16, side = (int) Math.ceil(Math.sqrt(PLAYERS));
            for (int i = 0; i < PLAYERS; i++) {
                // Extra room between columns, because the last step flies everyone east.
                FakePlayer fake = new FakePlayer(server, i + 1, (i % side) * (apart + 1000), (i / side) * apart, DISTANCE);
                if (SEASONS) SeasonsHooks.pretendModded(fake.player);
                players.add(fake);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("The dummy server needs updating for this version", e);
        }
        say("started: seasons=%s players=%d distance=%d", SEASONS, PLAYERS, DISTANCE);
    }

    private void tick(MinecraftServer server) {
        double millis = (System.nanoTime() - tickStart) / 1e6;
        if (measuring) times.add(millis);
        double speed = step >= 0 && !done && !FAR ? STEPS.get(step).speed : 0;
        for (FakePlayer fake : players) fake.tick(speed);
        if (done) return;

        waited++;
        if (step < 0) {
            if (!worldReady(server)) return;
            if (PREGEN > 0) FarTerrain.pregen(server, PREGEN);
            if (FAR) nextFar(server);
            else next(server);
        } else if (FAR) {
            if (waited < FAR_STEPS.get(step).settle) return;
            say("%-26s %s", FAR_STEPS.get(step).name, FarTerrain.compare(server, 0, 0, DISTANCE - 2));
            nextFar(server);
        } else if (!measuring) {
            if (waited < STEPS.get(step).settle || (SEASONS && speed == 0 && waited < 12000 && SeasonsHooks.ready(server) > 0)) return;
            if (SEASONS) SeasonsHooks.speed(1);
            // One plain tick at normal speed first, then start from clean counts.
            for (FakePlayer fake : players) fake.takeCounts();
            caughtUpBefore = SEASONS ? SeasonsHooks.caughtUp() : 0;
            times.clear();
            if (SEASONS && STEPS.get(step).name.startsWith("far terrain")) SeasonsHooks.askForFarTerrain(players);
            measuring = true;
            waited = 0;
        } else if (waited >= MEASURE) {
            report(server);
            measuring = false;
            next(server);
        }
    }

    /** The land around the players has loaded, and (with the mod) been caught up. */
    private boolean worldReady(MinecraftServer server) {
        if (waited % 20 != 0) return false;
        int now = tickingChunks(server.overworld());
        unchanged = now == loaded && now > PLAYERS * 50 ? unchanged + 1 : 0;
        loaded = now;
        if (unchanged < 10 || (SEASONS && SeasonsHooks.ready(server) > 0)) return false;
        say("world ready after %d ticks: %d chunks ticking, %d%% water, seed %d", waited, now, waterShare(server.overworld()), server.overworld().getSeed());
        return true;
    }

    private void nextFar(MinecraftServer server) {
        waited = 0;
        if (++step == FAR_STEPS.size()) {
            done = true;
            say("finished");
            if (!STAY) server.halt(false);
            return;
        }
        Step s = FAR_STEPS.get(step);
        for (String command : s.commands) command(server, command);
        players.getFirst().moveTo(s.speed, 0);
        SeasonsHooks.speed(s.fast);
    }

    private void next(MinecraftServer server) {
        waited = 0;
        if (++step == STEPS.size()) {
            done = true;
            say("finished");
            if (!STAY) server.halt(false);
            return;
        }
        Step s = STEPS.get(step);
        for (String command : s.commands) {
            if (SEASONS || !command.startsWith("season")) command(server, command);
        }
        if (SEASONS) SeasonsHooks.speed(s.fast);
    }

    private void report(MinecraftServer server) {
        double[] sorted = times.stream().mapToDouble(d -> d).sorted().toArray();
        double mean = Arrays.stream(sorted).average().orElse(0);
        Map<String, Integer> packets = new TreeMap<>();
        for (FakePlayer fake : players) fake.takeCounts().forEach((type, n) -> packets.merge(type, n, Integer::sum));
        double per = (double) sorted.length * players.size();
        int blocks = packets.getOrDefault("ClientboundBlockUpdatePacket", 0) + packets.getOrDefault("ClientboundSectionBlocksUpdatePacket", 0);
        int all = packets.values().stream().mapToInt(n -> n).sum();
        say("%-24s tick mean %6.2f  median %6.2f  p95 %6.2f  p99 %6.2f  max %7.2f ms  over 50 ms: %d/%d | chunks %d entities %d caught up %d"
                        + " | per player per tick: %.1f packets, %.1f block updates, %.2f chunks, %.3f mod packets",
                STEPS.get(step).name, mean, at(sorted, 0.5), at(sorted, 0.95), at(sorted, 0.99), at(sorted, 1),
                Arrays.stream(sorted).filter(t -> t > 50).count(), sorted.length, tickingChunks(server.overworld()), entities(server.overworld()),
                SEASONS ? SeasonsHooks.caughtUp() - caughtUpBefore : 0, all / per, blocks / per,
                packets.getOrDefault("ClientboundLevelChunkWithLightPacket", 0) / per,
                packets.getOrDefault("ClientboundCustomPayloadPacket", 0) / per);
        if (PREGEN > 0) say("Distant Horizons: %s", FarTerrain.pregenStatus());
    }

    private static double at(double[] sorted, double share) {
        return sorted[(int) Math.min(sorted.length - 1, share * sorted.length)];
    }

    private static int entities(ServerLevel level) {
        int n = 0;
        for (var ignored : level.getAllEntities()) n++;
        return n;
    }

    private static int waterShare(ServerLevel level) {
        int[] n = {0, 0};
        level.getChunkSource().chunkMap.forEachBlockTickingChunk(chunk -> {
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, 8, 8);
            if (!chunk.getBlockState(chunk.getPos().getBlockAt(8, y, 8)).getFluidState().isEmpty()) n[0]++;
            n[1]++;
        });
        return n[1] == 0 ? 0 : 100 * n[0] / n[1];
    }

    private static int tickingChunks(ServerLevel level) {
        int[] n = {0};
        level.getChunkSource().chunkMap.forEachBlockTickingChunk(chunk -> n[0]++);
        return n[0];
    }

    private static void command(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }

    private static void say(String format, Object... args) {
        System.out.println("[SeasonsDummy] " + String.format(format, args));
    }
}
