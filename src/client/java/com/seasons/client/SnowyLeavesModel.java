package com.seasons.client;

import com.seasons.SeasonsMod;
import com.seasons.config.SeasonsConfig;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelModifier;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Leaf model wrapper that turns snow-covered leaves white.
 *
 * <p>Tinted leaves (oak, spruce, birch...) have grey textures coloured by a tint, so they just get
 * a frosty tint. Vanilla already does this through {@link SnowyLeafTint}, but Sodium and Iris
 * compute leaf tints their own way and skip it, so the frosted colour is baked straight into the
 * quad vertices here, which every renderer respects.
 *
 * <p>Leaves with fixed colours (cherry, pale oak, azalea, poplar) can't be tinted white, so they
 * swap to a white variant of their own texture. The variants are generated when textures load
 * from whatever leaf textures are active, resource packs' own included ({@link SnowyLeafTextures}),
 * so the mod ships no copies of the textures.
 */
public final class SnowyLeavesModel extends WrapperBlockStateModel {
    /** Leaves with a generated snowy (near-white) texture, and the tint that turns it back into roughly their own colour under light snow. */
    private static final Map<Block, Integer> FIXED_COLOR_LEAVES = Map.of(
            Blocks.CHERRY_LEAVES, 0xFFCAE3,
            Blocks.PALE_OAK_LEAVES, 0x90968D,
            Blocks.AZALEA_LEAVES, 0x6F8D36,
            Blocks.FLOWERING_AZALEA_LEAVES, 0x839250,
            Blocks.YELLOW_POPLAR_LEAVES, 0xFFAB33,
            Blocks.RED_POPLAR_LEAVES, 0xC43932,
            Blocks.ORANGE_POPLAR_LEAVES, 0xF26F1F);

    /** A leaf texture and its white variant. */
    private record Variant(TextureAtlasSprite plain, TextureAtlasSprite snowy) {}

    /** For fixed-colour leaves: every texture they may be drawn with. Null for tinted leaves. */
    private final Variant[] variants;
    private final int ownColor;

    private SnowyLeavesModel(BlockStateModel wrapped, BlockState state, ModelBaker baker) {
        super(wrapped);
        Integer color = FIXED_COLOR_LEAVES.get(state.getBlock());
        // With no variants (a resource pack could leave them out) these leaves just stay as they are.
        this.variants = color == null ? null : SnowyLeafTextures.of(state.getBlock()).stream()
                .map(id -> new Variant(sprite(baker, id), sprite(baker, SnowyLeafTextures.snowy(id))))
                .filter(v -> v.plain != null && v.snowy != null).toArray(Variant[]::new);
        this.ownColor = color == null ? 0xFFFFFF : color;
    }

    private static TextureAtlasSprite sprite(ModelBaker baker, Identifier id) {
        TextureAtlasSprite sprite = baker.materials().get(new Material(id), () -> SeasonsMod.MOD_ID + ":snowy_leaves").sprite();
        return sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation()) ? null : sprite;
    }

    static Set<Block> fixedColorLeaves() {
        return FIXED_COLOR_LEAVES.keySet();
    }

    /** Wraps every leaf block's model after baking. */
    public static void register() {
        SnowyLeafTextures.register();
        ModelLoadingPlugin.register(ctx -> ctx.modifyBlockModelAfterBake().register(ModelModifier.WRAP_PHASE,
                (model, context) -> context.state().getBlock() instanceof LeavesBlock
                        ? new SnowyLeavesModel(model, context.state(), context.baker()) : model));
    }

    private Variant variantOf(QuadView q) {
        for (Variant variant : variants) if (usesSprite(q, variant.plain)) return variant;
        return null;
    }

    /** True if the middle of the quad's texture coordinates falls inside {@code sprite}. */
    private static boolean usesSprite(QuadView q, TextureAtlasSprite sprite) {
        float u = (q.u(0) + q.u(1) + q.u(2) + q.u(3)) / 4f, v = (q.v(0) + q.v(1) + q.v(2) + q.v(3)) / 4f;
        return u >= sprite.getU0() && u <= sprite.getU1() && v >= sprite.getV0() && v <= sprite.getV1();
    }

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state,
                          RandomSource random, Predicate<Direction> cullTest) {
        float frost = SeasonsConfig.get().enableSnowyLeaves ? SnowyLeafTint.frostAmount(level, pos) : 0f;
        if (frost <= 0f) {
            // Whoever colors these quads asks the leaf's tint, which needn't look for snow again.
            SnowyLeafTint.knowFrost(level, pos, 0f);
            try {
                super.emitQuads(emitter, level, pos, state, random, cullTest);
            } finally {
                SnowyLeafTint.forgetFrost();
            }
            return;
        }

        if (variants != null && variants.length > 0) {
            // Same leaf pattern, in white: point the quads at the snowy texture and frost them.
            int frosted = 0xFF000000 | SeasonColors.blend(ownColor, SeasonColors.SNOW_FROST, frost);
            emitter.pushTransform(q -> {
                // Only quads drawn with a leaf texture. Resource packs can add other parts to leaf
                // models (lights, glowing flowers) that use their own textures; those stay as they are.
                Variant variant = variantOf(q);
                if (variant == null) return true;
                TextureAtlasSprite plain = variant.plain, snowy = variant.snowy;
                for (int v = 0; v < 4; v++) {
                    float u = (q.u(v) - plain.getU0()) / (plain.getU1() - plain.getU0());
                    float w = (q.v(v) - plain.getV0()) / (plain.getV1() - plain.getV0());
                    q.uv(v, snowy.getU(u), snowy.getV(w));
                    q.color(v, frosted);
                }
                q.tintIndex(-1);
                return true;
            });
            wrapped.emitQuads(emitter, level, pos, state, random, cullTest);
            emitter.popTransform();
            return;
        }

        BlockTintSource source = Minecraft.getInstance().getBlockColors().getTintSource(state, 0);
        if (source == null) {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
            return;
        }
        // The tint source is wrapped in SnowyLeafTint, which adds the frost.
        int frosted = 0xFF000000 | (source instanceof SnowyLeafTint tint
                ? tint.colorInWorld(state, level, pos, frost) : source.colorInWorld(state, level, pos));
        emitter.pushTransform(q -> {
            if (q.tintIndex() >= 0) {
                q.tintIndex(-1);
                for (int v = 0; v < 4; v++) q.color(v, frosted);
            }
            return true;
        });
        wrapped.emitQuads(emitter, level, pos, state, random, cullTest);
        emitter.popTransform();
    }
}
