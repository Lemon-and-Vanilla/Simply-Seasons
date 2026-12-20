package com.seasons.client.compat.xaero;

import com.seasons.client.compat.SeasonFreeMaps;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** While Xaero looks up a grass, leaf or water color, the seasonal tints stay out of it. */
@Pseudo
@Mixin(targets = "xaero.map.biome.BlockTintProvider", remap = false)
public abstract class XaeroTintMixin {
    @Inject(method = {"getBiomeColor", "getBlockTint"}, at = @At("HEAD"))
    private void seasons$beginNeutral(CallbackInfoReturnable<Integer> cir) {
        SeasonFreeMaps.beginNeutral();
    }

    @Inject(method = {"getBiomeColor", "getBlockTint"}, at = @At("RETURN"))
    private void seasons$endNeutral(CallbackInfoReturnable<Integer> cir) {
        SeasonFreeMaps.endNeutral();
    }
}
