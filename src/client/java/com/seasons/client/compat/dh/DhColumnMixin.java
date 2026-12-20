package com.seasons.client.compat.dh;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.seasons.client.compat.DhColumns;
import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.dataObjects.transformers.FullDataToRenderDataTransformer;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Where Distant Horizons reads each saved column to draw it: it gets the column as it should look
 * this season ({@link DhColumns}). What it has saved doesn't change.
 */
@Mixin(value = FullDataToRenderDataTransformer.class, remap = false)
abstract class DhColumnMixin {
    @WrapOperation(method = "transformCompleteFullDataToColumnData", at = @At(value = "INVOKE",
            target = "Lcom/seibel/distanthorizons/core/dataObjects/fullData/sources/FullDataSourceV2;getColumnAtRelPos(II)Lit/unimi/dsi/fastutil/longs/LongArrayList;"))
    private static LongArrayList seasons$inSeason(FullDataSourceV2 source, int x, int z, Operation<LongArrayList> original,
                                                  @Local(argsOnly = true) IClientLevelWrapper level) {
        return DhColumns.inSeason(source, x, z, original.call(source, x, z), level);
    }
}
