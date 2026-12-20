package com.seasons.gametest;

import com.seasons.client.SeasonColors;
import com.seasons.client.SnowyLeafTint;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/**
 * Autumn leaf colors: at the peak of autumn, oak and birch leaves should come out red, orange
 * and yellow from the noise map, both through the tint code and on screen. Run it with Sodium
 * too ({@code -PwithSodium}): Sodium has its own leaf colors and skips the mod's unless the
 * mod's tint is registered so that Sodium sees it.
 */
public class AutumnLeavesTest implements FabricClientGameTest {
    private static final int X0 = -40, X1 = 40, Y0 = -60, Y1 = -45;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Only.skip(this, context)) return;
        boolean sodium = FabricLoader.getInstance().isModLoaded("sodium");
        System.out.println("[SeasonsTest] leaves: sodium loaded = " + sodium);

        checkNoiseSpread();
        checkNoGreenGap();

        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            server.runCommand("gamemode spectator @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamerule max_block_modifications 10000000");
            server.runCommand("weather clear");
            server.runCommand("time set 6000");
            server.runCommand("season set autumn");
            server.runCommand("season skip 4"); // 62% through the year: the peak of the autumn colors
            // A wall of oak leaves along a line where the noise gives all three colors, with a
            // band of birch along the bottom and white concrete behind (so no grass or sky shows
            // through the gaps).
            int z = wallRow();
            System.out.println("[SeasonsTest] leaves: wall at z=" + z);
            server.runCommand("tp @p 0 -52 " + (z - 26) + " 0 0");
            context.waitTicks(60); // load the chunks there before building
            server.runCommand("fill " + X0 + " " + Y0 + " " + (z + 1) + " " + X1 + " " + (Y1 + 6) + " " + (z + 1) + " minecraft:white_concrete");
            server.runCommand("fill " + X0 + " " + Y0 + " " + z + " " + X1 + " " + Y1 + " " + z + " minecraft:oak_leaves[persistent=true]");
            server.runCommand("fill " + X0 + " " + Y0 + " " + z + " " + X1 + " " + (Y0 + 3) + " " + z + " minecraft:birch_leaves[persistent=true]");
            context.waitTicks(200);

            double progress = context.computeOnClient(c -> SeasonColors.progressForTests());
            System.out.printf("[SeasonsTest] leaves: color progress %.3f%n", progress);
            check(progress > 0.55 && progress < 0.7, "Colors aren't at the autumn peak: " + progress);

            String wiring = context.computeOnClient(AutumnLeavesTest::wiring);
            System.out.println("[SeasonsTest] leaves: " + wiring);
            check(!wiring.contains("MISSING"), "Leaf tint isn't wired in: " + wiring);

            int[] tintBins = context.computeOnClient(AutumnLeavesTest::tintBins);
            int tinted = tintBins[0] + tintBins[1] + tintBins[2] + tintBins[3];
            System.out.printf("[SeasonsTest] leaves: tint code around the player red %d, orange %d, yellow %d, other %d%n",
                    tintBins[0], tintBins[1], tintBins[2], tintBins[3]);
            check(tintBins[0] > tinted / 20 && tintBins[1] > tinted / 20 && tintBins[2] > tinted / 20,
                    "The tint code doesn't give all three colors");

            Path shot = context.takeScreenshot(sodium ? "autumn-leaves-sodium" : "autumn-leaves");
            int[] screen = screenBins(shot);
            int leafy = screen[0] + screen[1] + screen[2] + screen[3];
            System.out.printf("[SeasonsTest] leaves: on screen red %d, orange %d, yellow %d, green %d (of %d colored pixels)%n",
                    screen[0], screen[1], screen[2], screen[3], leafy);
            check(leafy > 10000, "Not enough colored pixels on screen: " + leafy);
            check(screen[3] < leafy / 10, "Leaves on screen are still green");
            for (int i = 0; i < 3; i++) {
                check(screen[i] > leafy / 30, "Leaves on screen are missing color " + i + " (red, orange, yellow)");
            }

            // Late autumn and early winter: browning, with no green coming back in between.
            for (String[] stage : new String[][] {{"2", "late-autumn"}, {"2", "autumn-end"}, {"2", "early-winter"}}) {
                server.runCommand("season skip " + stage[0]);
                context.waitTicks(200);
                double at = context.computeOnClient(c -> SeasonColors.progressForTests());
                int[] bins = screenBins(context.takeScreenshot((sodium ? "sodium-" : "") + stage[1]));
                int colored = bins[0] + bins[1] + bins[2] + bins[3];
                System.out.printf("[SeasonsTest] leaves: %s (%.3f) on screen red %d, orange %d, yellow %d, green %d%n",
                        stage[1], at, bins[0], bins[1], bins[2], bins[3]);
                check(bins[3] < colored / 10, "Leaves turned green again at " + stage[1]);
            }
        }
    }

    /** A row (z) where the oak noise along the wall gives the most even mix of red, orange and yellow. */
    private static int wallRow() {
        int best = 0, bestScore = -1;
        for (int z = 0; z <= 256; z += 4) {
            int[] bins = new int[4];
            for (int x = X0; x <= X1; x++) bins[bin(SeasonColors.autumnColorForTests(x, Y1, z, false))]++;
            int score = Math.min(bins[0], Math.min(bins[1], bins[2]));
            if (score > bestScore) {
                bestScore = score;
                best = z;
            }
        }
        return best;
    }

    /** From the autumn peak to the end of winter, oak and birch leaves never go back to green. */
    private static void checkNoGreenGap() {
        int worst = 0;
        double worstAt = 0;
        for (double p = 0.62; p <= 0.97; p += 0.005) {
            int green = 0;
            for (int x = -60; x < 60; x += 3) {
                for (int z = -60; z < 60; z += 3) {
                    if (bin(SeasonColors.leafColorForTests(0x77AB2F, x, 70, z, false, p)) == 3) green++;
                    if (bin(SeasonColors.leafColorForTests(0x80A755, x, 70, z, true, p)) == 3) green++;
                }
            }
            if (green > worst) {
                worst = green;
                worstAt = p;
            }
        }
        System.out.printf("[SeasonsTest] leaves: greenest point after the peak %d leaves at %.3f%n", worst, worstAt);
        check(worst == 0, "Leaves go green again between autumn and winter (" + worst + " at " + worstAt + ")");
    }

    /** The noise map alone gives a good share of all three colors. */
    private static void checkNoiseSpread() {
        int[] bins = new int[4];
        for (int x = -400; x < 400; x += 3) {
            for (int z = -400; z < 400; z += 3) bins[bin(SeasonColors.autumnColorForTests(x, 70, z, false))]++;
        }
        int total = bins[0] + bins[1] + bins[2] + bins[3];
        System.out.printf("[SeasonsTest] leaves: noise map red %d%%, orange %d%%, yellow %d%%%n",
                bins[0] * 100 / total, bins[1] * 100 / total, bins[2] * 100 / total);
        for (int i = 0; i < 3; i++) check(bins[i] > total / 8, "The noise map hardly gives color " + i);
    }

    /** Which tint the vanilla renderer and (if present) Sodium use for oak and birch leaves. */
    private static String wiring(Minecraft client) {
        BlockColors colors = client.getBlockColors();
        StringBuilder out = new StringBuilder();
        for (Block block : new Block[] {Blocks.OAK_LEAVES, Blocks.BIRCH_LEAVES}) {
            BlockTintSource source = colors.getTintSource(block.defaultBlockState(), 0);
            out.append(name(block)).append(" vanilla=").append(source instanceof SnowyLeafTint ? "ok" : "MISSING").append(' ');
        }
        if (!FabricLoader.getInstance().isModLoaded("sodium")) return out.toString();
        try {
            Method providers = colors.getClass().getMethod("sodium$getProviders");
            Method overridden = colors.getClass().getMethod("sodium$getOverridenVanillaBlocks");
            @SuppressWarnings("unchecked") Map<Block, BlockTintSource[]> map = (Map<Block, BlockTintSource[]>) providers.invoke(colors);
            @SuppressWarnings("unchecked") Set<Block> own = (Set<Block>) overridden.invoke(colors);
            for (Block block : new Block[] {Blocks.OAK_LEAVES, Blocks.BIRCH_LEAVES}) {
                BlockTintSource[] sources = map.get(block);
                boolean ours = sources != null && sources.length > 0 && sources[0] instanceof SnowyLeafTint;
                out.append(name(block)).append(" sodium=").append(ours ? "ok" : "MISSING").append(' ');
            }
            out.append("oak sodium-override=").append(own.contains(Blocks.OAK_LEAVES) ? "ok" : "MISSING");
        } catch (ReflectiveOperationException e) {
            out.append("sodium reflection failed: ").append(e);
        }
        return out.toString();
    }

    /** Colors the tint code gives oak leaves across the area around the player (the patches are ~20 blocks wide). */
    private static int[] tintBins(Minecraft client) {
        BlockColors colors = client.getBlockColors();
        BlockState state = Blocks.OAK_LEAVES.defaultBlockState();
        BlockTintSource source = colors.getTintSource(state, 0);
        int[] bins = new int[4];
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = -64; x <= 64; x += 2) {
            for (int z = -64; z <= 64; z += 2) {
                p.set(x, Y1 + 10, z);
                bins[bin(source.colorInWorld(state, client.level, p))]++;
            }
        }
        return bins;
    }

    /** Red, orange, yellow and green pixels in the middle of the screenshot. */
    private static int[] screenBins(Path shot) {
        try {
            BufferedImage image = ImageIO.read(shot.toFile());
            int[] bins = new int[5];
            int w = image.getWidth(), h = image.getHeight();
            for (int y = h / 4; y < h * 3 / 4; y += 2) {
                for (int x = w / 8; x < w * 7 / 8; x += 2) bins[pixelBin(image.getRGB(x, y))]++;
            }
            return bins;
        } catch (Exception e) {
            throw new AssertionError("Couldn't read screenshot " + shot, e);
        }
    }

    /** 0 red, 1 orange, 2 yellow, 3 anything else (by hue). */
    private static int bin(int rgb) {
        float hue = hue(rgb);
        if (hue < 22 || hue >= 345) return 0;
        if (hue < 38) return 1;
        if (hue < 65) return 2;
        return 3;
    }

    /** As {@link #bin}, but 3 is green and 4 is grey, dark or sky. */
    private static int pixelBin(int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        if (max < 25 || max - min < max * 0.25f) return 4;
        float hue = hue(rgb);
        if (hue >= 65 && hue < 170) return 3;
        if (hue >= 170 && hue < 345) return 4;
        return bin(rgb);
    }

    private static float hue(int rgb) {
        float[] hsb = java.awt.Color.RGBtoHSB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, null);
        return hsb[0] * 360f;
    }

    private static String name(Block block) {
        return block.builtInRegistryHolder().key().identifier().getPath();
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
