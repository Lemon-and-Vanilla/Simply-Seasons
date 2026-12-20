package com.seasons.client;

import com.seasons.config.SeasonsConfig;
import com.seasons.mixin.BiomeAccessor;
import com.seasons.season.SeasonCalendar;
import com.seasons.season.TemperatureUnits;
import com.seasons.world.SeasonalGrowth;
import com.seasons.world.Temperature;
import com.seasons.world.TemperatureBlend;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.biome.Biome;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Debug panel on the right side of the screen that shows every term in the temperature model
 * at the player's position, plus what the world and player systems will do with it.
 * Toggle with the "Seasons temperature monitor" key (J by default).
 */
public final class TemperatureMonitor {
    private static final int LINE_HEIGHT = 10;
    private static final int PADDING = 3;

    private static boolean visible = false;
    private static List<Component> lines = List.of();

    private TemperatureMonitor() {}

    public static void toggle() {
        visible = !visible;
        if (visible) lines = List.of();
    }

    public static boolean isVisible() {
        return visible;
    }

    /** Rebuilt 4x a second; recomputing the heat scan every frame would be wasteful. */
    static void tick(Minecraft client) {
        if (!visible || client.player == null || client.level == null) return;
        if (client.player.tickCount % 5 != 0 && !lines.isEmpty()) return;
        lines = build(client.level, client.player);
    }

    static void render(GuiGraphicsExtractor gui) {
        Minecraft client = Minecraft.getInstance();
        if (!visible || client.player == null || lines.isEmpty()) return;
        if (client.getDebugOverlay().showDebugScreen()) return;

        Font font = client.font;
        int width = 0;
        for (Component line : lines) width = Math.max(width, font.width(line));
        int boxW = width + PADDING * 2;
        int boxH = lines.size() * LINE_HEIGHT + PADDING * 2 - 1;
        // Drop below the status-effect icons in the top-right corner when there are any.
        int top = client.player.getActiveEffects().isEmpty() ? 2 : 54;

        // Shrink to fit: stay clear of the hotbar/health rows at the bottom and leave the
        // left half of the screen for the season readout and chat.
        int maxH = gui.guiHeight() - top - 44;
        int maxW = gui.guiWidth() / 2;
        float scale = Math.min(1f, Math.min(maxH / (float) boxH, maxW / (float) boxW));
        scale = Math.max(0.5f, scale);

        Matrix3x2fStack pose = gui.pose();
        pose.pushMatrix();
        pose.translate(gui.guiWidth() - 2 - boxW * scale, top);
        pose.scale(scale, scale);
        gui.fill(0, 0, boxW, boxH, 0xA0000000);
        for (int i = 0; i < lines.size(); i++) {
            gui.text(font, lines.get(i), PADDING, PADDING + i * LINE_HEIGHT, 0xFFFFFFFF, false);
        }
        pose.popMatrix();
    }

    private static List<Component> build(ClientLevel level, LocalPlayer player) {
        List<Component> out = new ArrayList<>();
        SeasonsConfig cfg = SeasonsConfig.get();
        out.add(Component.literal("Temperature Monitor").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));

        if (!SeasonCalendar.isActive()) {
            out.add(Component.literal("Seasons inactive (server lacks mod?)").withStyle(ChatFormatting.RED));
            return out;
        }

        // --- Calendar ---
        double progress = SeasonCalendar.yearProgress();
        out.add(header("Calendar"));
        out.add(Component.literal(SeasonCalendar.season().id()).withStyle(SeasonCalendar.season().color())
                .append(value(String.format(" %d/%d", SeasonCalendar.dayOfSeason(), SeasonCalendar.daysPerSeason())))
                .append(label("  year ")).append(value(String.format("%.1f%%", progress * 100)))
                .append(label("  day/night ")).append(value("±" + TemperatureUnits.formatChange(SeasonCalendar.dailySwing(progress) * 25f, 1).substring(1))));
        out.add(label("Clock ").append(value(String.valueOf(level.getOverworldClockTime())))
                .append(label("  offset ")).append(value("+" + SeasonCalendar.timeOffset())));

        // --- Air temperature terms ---
        BlockPos pos = player.blockPosition();
        Holder<Biome> holder = level.getBiome(pos);
        Biome biome = holder.value();
        float base = biome.getBaseTemperature();
        float sensitivity = SeasonCalendar.seasonalSensitivity(base);
        boolean seasonal = (biome.hasPrecipitation() || TemperatureBlend.radius() > 0) && Temperature.hasSeasons(level);
        float seasonTerm = seasonal ? SeasonCalendar.seasonalOffset() * sensitivity : 0f;
        float dailyTerm = seasonal ? SeasonCalendar.dailyOffset() : 0f;
        float air = ((BiomeAccessor) (Object) biome).seasons$getTemperature(pos, level.getSeaLevel());
        float snowyTerm = seasonal ? SeasonCalendar.snowyBiomeCorrection(base, seasonTerm + dailyTerm) : 0f;
        float height = ((BiomeAccessor) (Object) biome).seasons$getVanillaTemperature(pos, level.getSeaLevel()) - base;
        // Whatever's left is the pull of neighbouring biomes (TemperatureBlend).
        float hotTerm = seasonal ? SeasonCalendar.climateBase(base) - base : 0f;
        float blendTerm = seasonal ? air - base - hotTerm - seasonTerm - dailyTerm - snowyTerm - height : 0f;
        TemperatureBlend.Blend blend = TemperatureBlend.sampleAt(level, pos).cells()[0];

        out.add(header("Air @ " + pos.getX() + " " + pos.getY() + " " + pos.getZ()));
        out.add(label("Biome ").append(value(holder.getRegisteredName().replace("minecraft:", "")))
                .append(label("  base ")).append(value(String.format("%.3f", base))));
        out.add(label("Season ").append(value(seasonal
                ? String.format("%+.3f (%+.3f x %.2f)", seasonTerm, SeasonCalendar.seasonalOffset(), sensitivity)
                : "n/a, no precipitation")));
        out.add(label("Day/night ").append(value(String.format("%+.3f", dailyTerm)))
                .append(label("  height ")).append(value(String.format("%+.3f", height))));
        if (hotTerm != 0f) {
            out.add(label("Hot biome ").append(value(String.format("%+.3f", hotTerm)))
                    .append(label(String.format("  (%.0f%% hot)", SeasonCalendar.hotness(base) * 100))));
        }
        out.add(label("Neighbours ").append(value(String.format("%+.3f", blendTerm)))
                .append(label(String.format("  (%d biomes in %d blocks, avg base %.3f)",
                        blend.bases().length, TemperatureBlend.radius(), blend.meanBase()))));
        if (snowyTerm != 0f) {
            out.add(label("Snowy biome ").append(value(String.format("%+.3f", snowyTerm)))
                    .append(label(SeasonCalendar.season() == com.seasons.season.Season.SUMMER ? "  (summer thaw)" : "  (held frozen)")));
        }
        out.add(label("Air ").append(value(String.format("%.3f = ", air))).append(celsius(SeasonCalendar.toCelsius(air))));

        // --- What the world does with it ---
        float warmth = air - Temperature.FREEZING;
        out.add(header("World"));
        String snow;
        if (!seasonal || !cfg.enableMelting) snow = "unaffected";
        else if (warmth > 0.02f) snow = String.format("thawing %.0f%%/roll", Math.min(1f, warmth * 4f) * 100);
        else if (warmth < -0.1f) snow = level.isRaining() ? "piling (max " + cfg.winterSnowLayers + ")" : "frozen, holding";
        else snow = "near freezing";
        out.add(label("Precip ").append(value(biome.getPrecipitationAt(pos, level.getSeaLevel()).name().toLowerCase()
                        + (level.isRaining() ? " (falling)" : " (clear)")))
                .append(label("  snow/ice ")).append(value(snow)));
        float snowBelow = SeasonCalendar.toCelsius(Temperature.FREEZING + Temperature.snowLineOffset(pos.getX(), pos.getZ()));
        out.add(label("Snow line ").append(value("snows below " + TemperatureUnits.format(snowBelow, 1)))
                .append(label("  (band " + TemperatureUnits.formatChange(Temperature.snowLineBlendFahrenheit() * 5f / 9f, 0).substring(1) + ")")));
        String growth;
        if (!cfg.enableSeasonalCrops || !Temperature.hasSeasons(level)) growth = "unaffected";
        else if (Temperature.isSheltered(level, pos)) growth = "100% (sheltered)";
        else growth = String.format("%.0f%%", SeasonalGrowth.growthChance(SeasonCalendar.toCelsius(air)) * 100);
        out.add(label("Crop growth ").append(value(growth)));

        // --- What the player feels ---
        Temperature.FeltBreakdown felt = Temperature.feltBreakdown(player);
        out.add(header("Player"));
        out.add(label("Cave ").append(value(signedC(felt.caveAdjust())))
                .append(label("  heat ")).append(value(signedC(felt.heat()))));
        out.add(label("Leather ").append(value(String.format("%s (%d pc)", signedC(felt.insulationBonus()), felt.insulationPieces())))
                .append(label("  water ")).append(value(signedC(felt.waterPenalty()))));

        String status;
        ChatFormatting statusColor;
        float f = felt.felt();
        if (!cfg.enablePlayerTemperature) {
            status = "effects off";
            statusColor = ChatFormatting.GRAY;
        } else if (f < cfg.freezingPointCelsius) {
            status = player.canFreeze() ? "FREEZING" : "freezing (immune)";
            statusColor = ChatFormatting.AQUA;
        } else if (f > cfg.heatStrokeCelsius) {
            status = player.isInWater() ? "hot (in water)" : "HEAT STRESS";
            statusColor = ChatFormatting.RED;
        } else if (f < 5f) {
            status = "cold";
            statusColor = ChatFormatting.DARK_AQUA;
        } else if (f > 30f) {
            status = "warm";
            statusColor = ChatFormatting.GOLD;
        } else {
            status = "comfortable";
            statusColor = ChatFormatting.GREEN;
        }
        out.add(label("Felt ").append(celsius(f)).append(label("  ")).append(Component.literal(status).withStyle(statusColor)));
        out.add(label("Frozen ").append(value(player.getTicksFrozen() + "/" + player.getTicksRequiredToFreeze()))
                .append(label("  limits <" + TemperatureUnits.format(cfg.freezingPointCelsius, 0)
                        + " / >" + TemperatureUnits.format(cfg.heatStrokeCelsius, 0))));
        return out;
    }

    private static Component header(String text) {
        return Component.literal("- " + text + " -").withStyle(ChatFormatting.YELLOW);
    }

    private static MutableComponent label(String text) {
        return Component.literal(text).withStyle(ChatFormatting.GRAY);
    }

    private static MutableComponent value(String text) {
        return Component.literal(text).withStyle(ChatFormatting.WHITE);
    }

    private static String signedC(float c) {
        return TemperatureUnits.formatChange(c, 1);
    }

    private static Component celsius(float c) {
        return Component.literal(TemperatureUnits.format(c, 1)).withColor(SeasonHud.colorFor(c));
    }
}
