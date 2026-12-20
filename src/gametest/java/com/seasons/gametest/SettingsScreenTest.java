package com.seasons.gametest;

import com.seasons.SeasonsMod;
import com.seasons.config.SeasonsConfig;
import com.seasons.season.SeasonCalendar;
import com.terraformersmc.modmenu.ModMenu;
import me.shedaniel.clothconfig2.api.AbstractConfigEntry;
import me.shedaniel.clothconfig2.gui.ClothConfigScreen;
import me.shedaniel.clothconfig2.gui.entries.BooleanListEntry;
import me.shedaniel.clothconfig2.gui.entries.IntegerListEntry;
import me.shedaniel.clothconfig2.gui.entries.IntegerSliderEntry;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** The settings screen (Cloth Config, opened the way Mod Menu does): complete, saves, and takes effect at once. */
public class SettingsScreenTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        if (!FabricLoader.getInstance().isModLoaded("cloth-config") || !FabricLoader.getInstance().isModLoaded("modmenu")) {
            System.out.println("[SeasonsTest] settings: skipped, Cloth Config or Mod Menu isn't installed");
            return;
        }
        Cloth.run(context);
    }

    /** Apart, so nothing of Cloth Config is loaded without it. */
    private static final class Cloth {
        static void run(ClientGameTestContext context) {
            List<String> names = settings();
            for (String name : names) {
                check(Language.getInstance().has("config.seasons." + name), "no name for " + name);
                check(Language.getInstance().has("config.seasons." + name + ".tip"), "no explanation for " + name);
            }
            open(context);
            int shown = context.computeOnClient(client -> entries((ClothConfigScreen) client.gui.screen()).size());
            System.out.println("[SeasonsTest] settings: " + shown + " on the screen, " + names.size() + " in the file");
            check(shown == names.size(), "screen shows " + shown + " settings of " + names.size());
            for (String name : names) context.runOnClient(client -> find(client.gui.screen(), name));
            context.runOnClient(client -> client.gui.setScreen(null));

            SeasonsConfig original = SeasonsConfig.get();
            try (TestSingleplayerContext world = context.worldBuilder().create()) {
                context.waitTicks(60);
                open(context);
                for (int i = 0; i < 7; i++) {
                    int tab = i;
                    context.runOnClient(client -> {
                        ((ClothConfigScreen) client.gui.screen()).selectedCategoryIndex = tab;
                        client.gui.screen().resize(client.getWindow().getGuiScaledWidth(), client.getWindow().getGuiScaledHeight());
                    });
                    context.waitTicks(5);
                    context.takeScreenshot("settings-" + tab);
                }
                // Saved without changes: nothing happens.
                context.runOnClient(client -> ((ClothConfigScreen) client.gui.screen()).saveAll(false));
                check(SeasonsConfig.get() == original, "saving without changes replaced the settings");

                context.runOnClient(client -> {
                    ClothConfigScreen screen = (ClothConfigScreen) client.gui.screen();
                    press(find(screen, "showHud"));
                    press(find(screen, "enableSeasonalColors"));
                    ((IntegerSliderEntry) find(screen, "seasonalDayLength")).setValue(150);
                    ((IntegerListEntry) find(screen, "daysPerSeason")).setValue("12");
                    screen.saveAll(false);
                });
                context.waitTicks(20);
                SeasonsConfig saved = SeasonsConfig.get();
                int live = world.getServer().computeOnServer(s -> SeasonCalendar.daysPerSeason());
                String file = read();
                System.out.printf("[SeasonsTest] settings: saved hud %b, colors %b, day length %.2f, days %d (live %d)%n",
                        saved.showHud, saved.enableSeasonalColors, saved.seasonalDayLength, saved.daysPerSeason, live);
                check(saved.showHud != original.showHud && saved.enableSeasonalColors != original.enableSeasonalColors,
                        "switches weren't saved");
                check(Math.abs(saved.seasonalDayLength - 1.5f) < 1e-4f && saved.daysPerSeason == 12, "numbers weren't saved");
                check(live == 12, "the running world still has " + live + " days per season");
                check(file.contains("\"daysPerSeason\": 12") && file.contains("\"seasonalDayLength\": 1.5"), "the file wasn't written");
                int same = 0;
                for (String name : names) if (value(name, saved).equals(value(name, original))) same++;
                check(same == names.size() - 4, "other settings changed too: " + (names.size() - same));
                context.runOnClient(client -> client.gui.setScreen(null));
                context.waitTicks(20);
                // Opened again, it shows what was saved.
                open(context);
                int days = context.computeOnClient(client -> (Integer) find(client.gui.screen(), "daysPerSeason").getValue());
                check(days == 12, "reopened screen shows " + days + " days");
                context.runOnClient(client -> client.gui.setScreen(null));
            } finally {
                SeasonsConfig.edit(cfg -> {
                    for (String name : names) set(name, cfg, value(name, original));
                });
            }
        }

        private static void open(ClientGameTestContext context) {
            context.runOnClient(client -> {
                Screen screen = ModMenu.getConfigScreen(SeasonsMod.MOD_ID, client.gui.screen());
                check(screen instanceof ClothConfigScreen, "Mod Menu has no settings screen for Seasons");
                client.gui.setScreen(screen);
            });
            context.waitTicks(5);
        }

        private static List<AbstractConfigEntry<?>> entries(ClothConfigScreen screen) {
            List<AbstractConfigEntry<?>> all = new ArrayList<>();
            screen.getCategorizedEntries().values().forEach(all::addAll);
            return all;
        }

        private static AbstractConfigEntry<?> find(Screen screen, String name) {
            String label = Component.translatable("config.seasons." + name).getString();
            for (AbstractConfigEntry<?> entry : entries((ClothConfigScreen) screen)) {
                if (entry.getFieldName().getString().equals(label)) return entry;
            }
            throw new AssertionError("not on the screen: " + name);
        }

        /** Presses the Yes/No button, as a click would. */
        private static void press(AbstractConfigEntry<?> entry) {
            for (GuiEventListener child : ((BooleanListEntry) entry).children()) {
                if (child instanceof Button button) {
                    button.onPress(new MouseButtonEvent(0, 0, new MouseButtonInfo(0, 0)));
                    return;
                }
            }
            throw new AssertionError("no button");
        }
    }

    /** Every setting a player can change. */
    private static List<String> settings() {
        List<String> names = new ArrayList<>();
        for (Field field : SeasonsConfig.class.getFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && !field.getName().equals("configVersion")) names.add(field.getName());
        }
        return names;
    }

    private static Object value(String name, SeasonsConfig cfg) {
        try {
            return SeasonsConfig.class.getField(name).get(cfg);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void set(String name, SeasonsConfig cfg, Object value) {
        try {
            SeasonsConfig.class.getField(name).set(cfg, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static String read() {
        try {
            return Files.readString(SeasonsConfig.path());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
