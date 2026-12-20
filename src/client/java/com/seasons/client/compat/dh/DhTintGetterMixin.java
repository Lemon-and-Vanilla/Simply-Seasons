package com.seasons.client.compat.dh;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.seasons.client.SeasonColors;
import com.seasons.client.compat.DhGrass;
import com.seibel.distanthorizons.common.wrappers.block.AbstractDhTintGetter;
import com.seibel.distanthorizons.common.wrappers.block.BlockStateWrapper;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ColorResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Distant Horizons remembers one grass color per biome: give it the one without patches (see {@link DhGrass}). */
@Mixin(value = AbstractDhTintGetter.class, remap = false)
abstract class DhTintGetterMixin {
    @Shadow protected BlockStateWrapper blockStateWrapper;

    @WrapMethod(method = "getBlockTint")
    private int seasons$withoutPatches(BlockPos pos, ColorResolver resolver, Operation<Integer> original) {
        if (resolver != BiomeColors.GRASS_COLOR_RESOLVER) return original.call(pos, resolver);
        DhGrass.grassColored(blockStateWrapper.blockState);
        SeasonColors.withoutPatches(true);
        try {
            return original.call(pos, resolver);
        } finally {
            SeasonColors.withoutPatches(false);
        }
    }
}
