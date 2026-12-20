package com.seasons.client.compat.xaero;

import com.seasons.client.compat.SeasonFreeMaps;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Xaero keeps ready-made region images and redraws them from its saved block data when this key
 * changes (as it does after a resource pack change). Folding the season-free setting into the key
 * makes it redraw the whole existing map once with the seasons taken out, and again if the
 * setting is switched.
 */
@Pseudo
@Mixin(targets = "xaero.map.settings.ModSettings", remap = false)
public abstract class XaeroModSettingsMixin {
    /** Changed whenever the season-free rules change, so existing maps are redrawn with the new ones. */
    private static final int SEASON_FREE_KEY = 0x5EA5F002;

    @Inject(method = "getRegionCacheHashCode", at = @At("RETURN"), cancellable = true)
    private void seasons$includeSeasonFree(CallbackInfoReturnable<Integer> cir) {
        if (SeasonFreeMaps.enabled()) cir.setReturnValue(cir.getReturnValueI() * 31 + SEASON_FREE_KEY);
    }
}
