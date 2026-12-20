package com.seasons.client.compat.dh;

import com.llamalad7.mixinextras.sugar.Local;
import com.seasons.client.compat.DhGrass;
import com.seibel.distanthorizons.common.wrappers.block.ClientBlockStateColorCache;
import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Puts the winter grass patches on each column Distant Horizons colors (see {@link DhGrass}). */
@Mixin(value = ClientBlockStateColorCache.class, remap = false)
abstract class DhBlockColorMixin {
    @Shadow @Final private BlockState blockState;

    @ModifyArg(method = "getColor", index = 1, at = @At(value = "INVOKE",
            target = "Lcom/seibel/distanthorizons/coreapi/util/ColorUtil;multiplyARGBwithRGB(II)I"))
    private int seasons$patchyGrass(int tint, @Local(argsOnly = true) FullDataSourceV2 source, @Local(argsOnly = true) DhBlockPos pos) {
        int detail = Math.max(0, DhSectionPos.getDetailLevel(source.getPos()) - DhSectionPos.SECTION_MINIMUM_DETAIL_LEVEL);
        return DhGrass.patchy(blockState, tint, pos.getX(), pos.getZ(), 1 << detail);
    }
}
