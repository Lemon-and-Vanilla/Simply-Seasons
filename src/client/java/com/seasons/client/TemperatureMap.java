package com.seasons.client;

import com.seasons.season.SeasonCalendar;
import com.seasons.season.TemperatureUnits;
import com.seasons.world.Temperature;
import com.seasons.world.TemperatureBlend;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import org.joml.Matrix3x2fStack;

/**
 * Debug map of the air temperature around the player, seen from above (north up), out to
 * {@link #RADIUS} blocks. Blue is below freezing, green to red above; the dark line is the
 * freezing point, where rain turns to snow. Loaded chunks show the temperature at the ground
 * (including height); farther out it's the blended climate at sea level. Grey is not sent yet.
 * Toggle with the "Seasons temperature map" key (K by default).
 */
public final class TemperatureMap {
    static final int RADIUS = 256;
    private static final int SAMPLES = 64;
    private static final int BLOCKS_PER_SAMPLE = 2 * RADIUS / SAMPLES;
    private static final int PIXELS_PER_SAMPLE = 2;
    private static final int ROWS_PER_TICK = 8;
    private static final int UNKNOWN = 0xFF555555;

    private static boolean visible = false;
    private static final float[] temps = new float[SAMPLES * SAMPLES];
    private static final boolean[] known = new boolean[SAMPLES * SAMPLES];
    private static int nextRow = 0;
    private static int originX, originZ;
    private static boolean filled = false;
    private static float min, max;

    private TemperatureMap() {}

    public static void toggle() {
        visible = !visible;
        filled = false;
        nextRow = 0;
    }

    public static boolean isVisible() {
        return visible;
    }

    /** Samples a few rows each tick, so a full refresh takes {@code SAMPLES / ROWS_PER_TICK} ticks. */
    static void tick(Minecraft client) {
        if (!visible || client.player == null || client.level == null || !SeasonCalendar.isActive()) return;
        ClientLevel level = client.level;
        if (nextRow == 0) {
            // Snap to the sample grid so the map doesn't shimmer as you walk.
            originX = Math.floorDiv(client.player.getBlockX(), BLOCKS_PER_SAMPLE) * BLOCKS_PER_SAMPLE - RADIUS;
            originZ = Math.floorDiv(client.player.getBlockZ(), BLOCKS_PER_SAMPLE) * BLOCKS_PER_SAMPLE - RADIUS;
        }
        int spacing = TemperatureBlend.spacing();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int r = 0; r < ROWS_PER_TICK; r++, nextRow++) {
            if (nextRow >= SAMPLES) {
                nextRow = 0;
                filled = true;
                updateRange();
                break;
            }
            int z = originZ + nextRow * BLOCKS_PER_SAMPLE + BLOCKS_PER_SAMPLE / 2;
            for (int c = 0; c < SAMPLES; c++) {
                int x = originX + c * BLOCKS_PER_SAMPLE + BLOCKS_PER_SAMPLE / 2;
                int i = nextRow * SAMPLES + c;
                boolean sent = TemperatureBlend.radius() == 0
                        || TemperatureBlend.hasCell(level, Math.floorDiv(x, spacing), Math.floorDiv(z, spacing));
                known[i] = sent;
                if (!sent) continue;
                if (level.hasChunk(x >> 4, z >> 4)) {
                    pos.set(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), z);
                    temps[i] = Temperature.at(level, pos);
                } else {
                    temps[i] = TemperatureBlend.sampleAt(level, pos.set(x, level.getSeaLevel(), z)).seasonal();
                }
            }
        }
    }

    private static void updateRange() {
        min = Float.MAX_VALUE;
        max = -Float.MAX_VALUE;
        for (int i = 0; i < temps.length; i++) {
            if (!known[i]) continue;
            min = Math.min(min, temps[i]);
            max = Math.max(max, temps[i]);
        }
    }

    static void render(GuiGraphicsExtractor gui) {
        Minecraft client = Minecraft.getInstance();
        if (!visible || client.player == null || !filled) return;
        if (client.getDebugOverlay().showDebugScreen()) return;
        Font font = client.font;

        int map = SAMPLES * PIXELS_PER_SAMPLE;
        int pad = 3;
        int boxW = map + pad * 2, boxH = map + pad * 2 + 10 + 22;
        float scale = Math.max(0.5f, Math.min(1f, (gui.guiHeight() - 70) / (float) boxH));

        Matrix3x2fStack pose = gui.pose();
        pose.pushMatrix();
        pose.translate(2, 26);
        pose.scale(scale, scale);
        gui.fill(0, 0, boxW, boxH, 0xA0000000);
        gui.text(font, "Temp map ±" + RADIUS, pad, pad, 0xFFFFFFFF, false);

        int top = pad + 10;
        for (int row = 0; row < SAMPLES; row++) {
            for (int c = 0; c < SAMPLES; c++) {
                int i = row * SAMPLES + c;
                int color = known[i] ? color(temps[i]) : UNKNOWN;
                // The freezing line: where this sample and the next one over are on opposite sides.
                if (known[i] && (crosses(i, c + 1 < SAMPLES ? i + 1 : -1) || crosses(i, row + 1 < SAMPLES ? i + SAMPLES : -1))) {
                    color = 0xFF101830;
                }
                int x = pad + c * PIXELS_PER_SAMPLE, y = top + row * PIXELS_PER_SAMPLE;
                gui.fill(x, y, x + PIXELS_PER_SAMPLE, y + PIXELS_PER_SAMPLE, color);
            }
        }

        // The player: a dot, with a tick in the direction they're facing.
        int px = pad + (client.player.getBlockX() - originX) * PIXELS_PER_SAMPLE / BLOCKS_PER_SAMPLE;
        int pz = top + (client.player.getBlockZ() - originZ) * PIXELS_PER_SAMPLE / BLOCKS_PER_SAMPLE;
        double yaw = Math.toRadians(client.player.getYRot());
        int fx = px + (int) Math.round(-Math.sin(yaw) * 5), fz = pz + (int) Math.round(Math.cos(yaw) * 5);
        gui.fill(fx - 1, fz - 1, fx + 1, fz + 1, 0xFFFFFFFF);
        gui.fill(px - 2, pz - 2, px + 3, pz + 3, 0xFF000000);
        gui.fill(px - 1, pz - 1, px + 2, pz + 2, 0xFFFFFFFF);
        gui.text(font, "N", pad + map / 2 - 2, top + 1, 0xFFFFFFFF, true);

        // Legend: the colour scale from the coldest to the warmest spot on the map.
        int ly = top + map + 3;
        for (int k = 0; k < map; k++) {
            float t = min + (max - min) * k / (map - 1f);
            gui.fill(pad + k, ly, pad + k + 1, ly + 5, color(t));
        }
        String lo = TemperatureUnits.format(SeasonCalendar.toCelsius(min), 0);
        String hi = TemperatureUnits.format(SeasonCalendar.toCelsius(max), 0);
        gui.text(font, lo, pad, ly + 7, 0xFFFFFFFF, false);
        gui.text(font, hi, pad + map - font.width(hi), ly + 7, 0xFFFFFFFF, false);
        String here = "you " + TemperatureUnits.format(Temperature.celsiusAt(client.level, client.player.blockPosition()), 1);
        gui.text(font, here, pad + (map - font.width(here)) / 2, ly + 7, 0xFFFFFF80, false);
        pose.popMatrix();
    }

    private static boolean crosses(int i, int j) {
        if (j < 0 || !known[j]) return false;
        return (temps[i] < Temperature.FREEZING) != (temps[j] < Temperature.FREEZING);
    }

    /** Colour for a temperature: purple/blue below freezing, then green, yellow, orange, red. */
    static int color(float temperature) {
        float f = SeasonCalendar.toCelsius(temperature) * 9f / 5f + 32f;
        float[][] stops = {
                {-10f, 110, 40, 170}, {15f, 40, 80, 220}, {31.99f, 150, 205, 255},
                {32f, 150, 220, 130}, {55f, 60, 170, 60}, {75f, 230, 210, 60}, {90f, 240, 130, 40}, {110f, 200, 30, 30}};
        if (f <= stops[0][0]) return rgb(stops[0]);
        for (int k = 1; k < stops.length; k++) {
            if (f <= stops[k][0]) {
                float[] a = stops[k - 1], b = stops[k];
                float t = (f - a[0]) / (b[0] - a[0]);
                return 0xFF000000 | ((int) (a[1] + (b[1] - a[1]) * t) << 16) | ((int) (a[2] + (b[2] - a[2]) * t) << 8)
                        | (int) (a[3] + (b[3] - a[3]) * t);
            }
        }
        return rgb(stops[stops.length - 1]);
    }

    private static int rgb(float[] s) {
        return 0xFF000000 | ((int) s[1] << 16) | ((int) s[2] << 8) | (int) s[3];
    }
}
