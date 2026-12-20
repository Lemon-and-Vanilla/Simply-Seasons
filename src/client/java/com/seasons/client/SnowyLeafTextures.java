package com.seasons.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.serialization.MapCodec;
import com.seasons.SeasonsMod;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.fabricmc.fabric.api.client.rendering.v1.SpriteSourceRegistry;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.atlas.SpriteResourceLoader;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.block.Block;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Makes a near-white copy of every texture that fixed-colour leaves are drawn with, as textures
 * load. Listed as a source in {@code assets/minecraft/atlases/blocks.json}.
 *
 * <p>Resource packs may draw these leaves with textures of their own ({@code cherry_leaves_holes_0},
 * {@code flowering_azalea_leaves_unlit}), so it covers every block texture with the leaves' name in
 * its own name. Those that are mostly empty are lights, glowing flowers and the like, laid over the
 * leaves: they get no copy, and so keep shining through the snow.
 */
final class SnowyLeafTextures implements SpriteSource {
    private static final SnowyLeafTextures INSTANCE = new SnowyLeafTextures();
    private static final MapCodec<SnowyLeafTextures> CODEC = MapCodec.unit(INSTANCE);
    private static final FileToIdConverter BLOCK_TEXTURES = new FileToIdConverter("textures/block", ".png");
    /** Added to a texture's name for its white copy. */
    private static final String SUFFIX = "_seasons_snowy";
    /** A texture with less of its area filled than this isn't the leaves themselves. */
    private static final float LEAFY = 0.25f;
    /** The darkest and lightest grey in a copy, for colours the palette doesn't have. */
    private static final int DARK = 168, LIGHT = 238;

    /** Textures that got a white copy in the last (re)load. */
    private static final Set<Identifier> MADE = ConcurrentHashMap.newKeySet();

    private SnowyLeafTextures() {}

    static void register() {
        SpriteSourceRegistry.register(Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "snowy_leaves"), CODEC);
    }

    /** The textures this block may be drawn with that have a white copy. */
    static List<Identifier> of(Block leaves) {
        String name = BuiltInRegistries.BLOCK.getKey(leaves).getPath();
        return MADE.stream().filter(id -> id.getPath().contains(name)).sorted().toList();
    }

    static Identifier snowy(Identifier texture) {
        return texture.withSuffix(SUFFIX);
    }

    @Override
    public void run(ResourceManager resources, Output output) {
        MADE.clear();
        List<String> leaves = SnowyLeavesModel.fixedColorLeaves().stream()
                .map(block -> BuiltInRegistries.BLOCK.getKey(block).getPath()).toList();
        Int2IntMap palette = palette(resources);
        BLOCK_TEXTURES.listMatchingResources(resources).forEach((file, resource) -> {
            String path = file.getPath();
            if (leaves.stream().noneMatch(path::contains)) return;
            Identifier id = BLOCK_TEXTURES.fileToId(file).withPrefix("block/");
            output.add(snowy(id), (DiscardableLoader) loader -> whiten(id, resource, palette));
        });
    }

    /** Which grey stands in for each colour of the game's own leaves. Empty if it can't be read. */
    private static Int2IntMap palette(ResourceManager resources) {
        Int2IntMap palette = new Int2IntOpenHashMap();
        try (NativeImage from = palette(resources, "snowy_leaves_key"); NativeImage to = palette(resources, "snowy_leaves")) {
            for (int x = 0; x < Math.min(from.getWidth(), to.getWidth()); x++) {
                palette.put(from.getPixel(x, 0) & 0xFFFFFF, to.getPixel(x, 0) & 0xFFFFFF);
            }
        } catch (IOException e) {
            SeasonsMod.LOGGER.warn("Couldn't read the snowy leaf palette", e);
        }
        return palette;
    }

    private static NativeImage palette(ResourceManager resources, String name) throws IOException {
        return read(resources.getResourceOrThrow(Identifier.fromNamespaceAndPath(SeasonsMod.MOD_ID, "textures/palettes/" + name + ".png")));
    }

    private static NativeImage read(Resource resource) throws IOException {
        try (InputStream in = resource.open()) {
            return NativeImage.read(in);
        }
    }

    /** The white copy of a texture, or null if it's an overlay or can't be read. */
    private static SpriteContents whiten(Identifier id, Resource resource, Int2IntMap palette) {
        try (NativeImage image = read(resource)) {
            int filled = 0, darkest = 255, lightest = 0;
            int[] pixels = image.getPixels();
            for (int pixel : pixels) {
                if (pixel >>> 24 < 26) continue; // see-through
                filled++;
                if (palette.containsKey(pixel & 0xFFFFFF)) continue;
                darkest = Math.min(darkest, brightness(pixel));
                lightest = Math.max(lightest, brightness(pixel));
            }
            if (filled < pixels.length * LEAFY) return null;

            Optional<AnimationMetadataSection> animation = resource.metadata().getSection(AnimationMetadataSection.TYPE);
            int width = image.getWidth(), height = image.getHeight();
            FrameSize frame = animation.map(a -> a.calculateFrameSize(width, height)).orElse(new FrameSize(width, height));
            if (width % frame.width() != 0 || height % frame.height() != 0) return null;

            NativeImage white = new NativeImage(width, height, false);
            for (int y = 0, i = 0; y < height; y++) {
                for (int x = 0; x < width; x++, i++) {
                    int pixel = pixels[i], color = pixel & 0xFFFFFF, own;
                    if (palette.containsKey(color)) {
                        own = palette.get(color);
                    } else {
                        int grey = lightest <= darkest ? LIGHT : Math.clamp(DARK
                                + (LIGHT - DARK) * (long) (brightness(pixel) - darkest) / (lightest - darkest), DARK, LIGHT);
                        own = grey << 16 | grey << 8 | grey;
                    }
                    white.setPixel(x, y, pixel & 0xFF000000 | own);
                }
            }
            SpriteContents contents = new SpriteContents(snowy(id), frame, white, animation, List.of(), Optional.empty());
            MADE.add(id);
            return contents;
        } catch (IOException | RuntimeException e) {
            SeasonsMod.LOGGER.warn("Couldn't make a snowy copy of {}", id, e);
            return null;
        }
    }

    private static int brightness(int argb) {
        return (299 * (argb >> 16 & 255) + 587 * (argb >> 8 & 255) + 114 * (argb & 255)) / 1000;
    }

    @Override
    public MapCodec<? extends SpriteSource> codec() {
        return CODEC;
    }
}
