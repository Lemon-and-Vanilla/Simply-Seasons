package com.seasons.client.compat;

import com.seasons.SeasonsMod;
import com.seasons.config.SeasonsConfig;
import com.seasons.far.FarBiomes;
import com.seasons.far.SnowForecast;
import com.seasons.network.FarBiomesPayload;
import com.seasons.network.FarRequestPayload;
import com.seasons.network.FarWeatherPayload;
import com.seasons.world.Temperature;
import com.seasons.world.TemperatureBlend;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;

import it.unimi.dsi.fastutil.longs.LongArrayList;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Keeps Distant Horizons' far terrain in season. Distant Horizons draws land from a saved copy that
 * only changes while a player is near, so on its own it shows last winter's snow in summer, bare
 * ground in winter, and the leaf colors of whenever it was last drawn.
 *
 * <p>As it draws each column, {@code DhColumns} adds or takes away snow and ice to match a
 * {@link SnowForecast}, worked out here from the weather log the server sends. Only the drawing
 * changes: nothing Distant Horizons has saved does. This class decides when to draw everything
 * again: after the seasonal colors change, or once enough of the land would look different.
 *
 * <p>Nothing here refers to Distant Horizons itself ({@code DhHook} and {@code DhColumns} do), so it
 * loads fine without it. If an update to Distant Horizons breaks those, they're switched off.
 */
public final class FarTerrain {
    private static final boolean INSTALLED = FabricLoader.getInstance().isModLoaded("distanthorizons");

    /** Draw again once this share of the far columns would look different. */
    private static final float NOTICEABLE = 0.02f;
    /** How often to look whether it's snowed or thawed enough for that, in ticks. */
    private static final int CHECK_INTERVAL = 200;
    /** Climates looked at in that check. */
    private static final int CHECK_LIMIT = 4000;
    /** Redraws are at least this many times as far apart as the last one took. */
    private static final int REST = 4;
    private static final long SECOND = 1_000_000_000L;
    /** A redraw is over once no column has been drawn for this long. After that it's the player moving about. */
    private static final long REDRAW_OVER = SECOND / 2;
    /** Counted as a redraw's own time at most. */
    private static final long LONGEST_REDRAW = 30 * SECOND;
    /** After joining, wait this long (ticks) at most for everything to arrive before the first redraw. */
    private static final int PATIENCE = 300;
    /** Ask again for a tile that hasn't come after this long. */
    private static final long ASK_AGAIN = 30 * SECOND;
    private static final int MAX_CHUNKS = 512;

    /** What far terrain is being drawn with. Everything in view is drawn with the same one. */
    record View(ResourceKey<Level> dimension, int seaLevel, FarClimate climate, SnowForecast forecast) {}

    private static volatile View view;
    private static volatile boolean broken;
    /** When a far column was last drawn, and how many were drawn without knowing their climate. */
    private static volatile long lastColumn;
    private static volatile boolean guessed;

    private static FarWeatherPayload weather;
    private static final Map<ResourceKey<Level>, FarClimate> CLIMATES = new HashMap<>();
    private static final Map<Long, Long> ASKED = new HashMap<>();
    private static ResourceKey<Level> dimension;
    private static boolean subscribed, wanted, tilesComplete;
    private static int ticks;
    private static long redrawStarted, redrawTook;
    private static boolean redrawing;
    private static CompletableFuture<Float> check;
    private static int checkedGeneration, generation;

    /** For tests: how many times everything was drawn again, and columns changed in each way. */
    public static volatile int redraws;

    private FarTerrain() {}

    /** For tests: the climate far terrain is drawn with around a spot, or null if it isn't known. */
    public static TemperatureBlend.Sample climateAt(int x, int z) {
        View v = view;
        return v == null ? null : v.climate.at(x, z);
    }

    /** For tests: a redraw is due, but waiting its turn. */
    public static boolean waiting() {
        return wanted;
    }

    /** For tests and bug reports: what it's working with right now. */
    public static String state() {
        View v = view;
        return "view " + (v == null ? "none" : v.dimension.identifier()) + ", weather " + (weather == null ? "none" : weather.segments().size() + " segments")
                + ", tiles " + (tilesComplete ? "complete" : "missing") + ", asked " + ASKED.size() + ", wanted " + wanted
                + ", redraws " + redraws + " (last took " + redrawTook / 1_000_000 + " ms)" + (broken ? ", broken" : "");
    }

    /** Registers the receivers; called once at startup. */
    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(FarWeatherPayload.TYPE, (payload, context) -> weather = payload);
        ClientPlayNetworking.registerGlobalReceiver(FarBiomesPayload.TYPE, (payload, context) ->
                CLIMATES.computeIfAbsent(payload.dimension(), d -> new FarClimate()).accept(payload.tile(), payload.bases()));
    }

    public static boolean active() {
        return INSTALLED && !broken && SeasonsConfig.get().farTerrainSeasons;
    }

    /** The player left the world. */
    public static void clear() {
        view = null;
        weather = null;
        CLIMATES.clear();
        dimension = null;
        subscribed = false;
        leaveDimension();
    }

    private static void leaveDimension() {
        ASKED.clear();
        wanted = tilesComplete = guessed = false;
        ticks = 0;
        redrawStarted = redrawTook = 0;
        redrawing = false;
        check = null;
        generation++;
    }

    /** The seasonal grass and leaf colors changed. */
    public static void colorsChanged() {
        wanted = true;
    }

    /** Something went wrong in the Distant Horizons part: leave its terrain alone from now on. */
    static void breakDown(Throwable error) {
        if (broken) return;
        broken = true;
        view = null;
        SeasonsMod.LOGGER.warn("Seasons can't change this version of Distant Horizons' terrain, so far terrain "
                + "won't follow the seasons. Everything else works as usual.", error);
    }

    /** What to draw far terrain with in this dimension, or null to leave it as it is. Any thread. */
    static View viewFor(ResourceKey<Level> dimension) {
        lastColumn = System.nanoTime();
        View v = view;
        return v != null && v.dimension == dimension ? v : null;
    }

    /** A column was drawn by its own biome alone, because the climate around it hasn't arrived. Any thread. */
    static void guessed() {
        if (!guessed) guessed = true;
    }

    /** Every client tick while the server runs Seasons. */
    public static void tick(Minecraft client) {
        if (!INSTALLED || broken) return;
        if (!SeasonsConfig.get().farTerrainSeasons || !Temperature.hasSeasons(client.level)) {
            // Switched off mid-game: draw it all as Distant Horizons saved it.
            if (view != null && view.dimension == client.level.dimension()) {
                view = null;
                redraw();
            }
            return;
        }
        if (dimension != client.level.dimension()) {
            dimension = client.level.dimension();
            leaveDimension();
            wanted = true;
        }
        if (++ticks % 20 == 0 && client.player != null) askForTiles(client);
        timeRedraw();
        if (weather == null || broken) return;
        // Straight away, so what Distant Horizons draws from here on is in season.
        if (view == null || view.dimension != dimension) {
            view = newView(client);
            wanted = true;
        }
        if (ticks % CHECK_INTERVAL == 0) startCheck(client);
        if (check != null && check.isDone()) {
            if (checkedGeneration == generation && check.join() >= NOTICEABLE) wanted = true;
            check = null;
        }
        if (guessed && tilesComplete) {
            guessed = false;
            wanted = true;
        }
        if (wanted && rested() && (tilesComplete || ticks >= PATIENCE)) {
            view = newView(client);
            guessed = false;
            redraw();
        }
    }

    private static View newView(Minecraft client) {
        generation++;
        return new View(dimension, client.level.getSeaLevel(), CLIMATES.computeIfAbsent(dimension, d -> new FarClimate()),
                forecast(client));
    }

    private static SnowForecast forecast(Minecraft client) {
        return new SnowForecast(weather.segments(), weather.rates(), client.level.getGameTime());
    }

    /** Compares the land as drawn with how it should look now, on a background thread. */
    private static void startCheck(Minecraft client) {
        if (wanted || check != null) return;
        SnowForecast drawn = view.forecast, now = forecast(client);
        checkedGeneration = generation;
        check = CompletableFuture.supplyAsync(() -> drawn.changedBy(now, CHECK_LIMIT), Util.backgroundExecutor())
                .exceptionally(error -> {
                    SeasonsMod.LOGGER.warn("Couldn't check far terrain for changes", error);
                    return 0f;
                });
    }

    /** Whether it's been long enough since the last redraw, which depends on how long that one took. */
    private static boolean rested() {
        if (redrawStarted == 0) return true;
        return System.nanoTime() - redrawStarted >= Math.max(SeasonsConfig.get().farTerrainRedrawSeconds * SECOND, redrawTook * REST);
    }

    /** Keeps track of how long the last redraw took. */
    private static void timeRedraw() {
        if (!redrawing) return;
        long now = System.nanoTime();
        redrawTook = Math.max(0, Math.min(LONGEST_REDRAW, lastColumn - redrawStarted));
        if (now - redrawStarted > 2 * REDRAW_OVER && now - lastColumn > REDRAW_OVER || redrawTook == LONGEST_REDRAW) redrawing = false;
    }

    private static void redraw() {
        try {
            if (!DhHook.redraw()) return; // not ready yet: try again next tick
        } catch (Throwable t) {
            breakDown(t);
            return;
        }
        wanted = false;
        redrawStarted = System.nanoTime();
        redrawTook = 0;
        redrawing = true;
        redraws++;
    }

    /** Asks the server for the parts of the biome map within view that are still missing, nearest first. */
    private static void askForTiles(Minecraft client) {
        if (!ClientPlayNetworking.canSend(FarRequestPayload.TYPE)) return; // an older Seasons on the server
        int chunks;
        try {
            chunks = DhHook.viewDistance();
        } catch (Throwable t) {
            breakDown(t);
            return;
        }
        int tile = FarBiomes.TILE;
        int px = Math.floorDiv(client.player.getBlockX(), tile), pz = Math.floorDiv(client.player.getBlockZ(), tile);
        // A tile further than you can see, so the land you're heading for is known before it's drawn.
        int reach = (Math.min(MAX_CHUNKS, chunks) * 16 + TemperatureBlend.radius()) / tile + 2;
        FarClimate climate = CLIMATES.computeIfAbsent(dimension, d -> new FarClimate());
        climate.forgetBeyond(px, pz, 2 * reach);
        long now = System.nanoTime();
        LongArrayList ask = new LongArrayList();
        boolean complete = true;
        for (int ring = 0; ring <= reach; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                int step = Math.abs(dx) == ring ? 1 : 2 * ring;
                for (int dz = -ring; dz <= ring; dz += step) {
                    long key = TemperatureBlend.key(px + dx, pz + dz);
                    if (climate.has(key)) {
                        ASKED.remove(key);
                        continue;
                    }
                    complete = false;
                    Long asked = ASKED.get(key);
                    if (ask.size() >= FarRequestPayload.MAX_TILES || asked != null && now - asked < ASK_AGAIN) continue;
                    ASKED.put(key, now);
                    ask.add(key);
                }
            }
        }
        tilesComplete = complete;
        if (subscribed && ask.isEmpty()) return;
        subscribed = true;
        ClientPlayNetworking.send(new FarRequestPayload(dimension, ask.toLongArray()));
    }
}
