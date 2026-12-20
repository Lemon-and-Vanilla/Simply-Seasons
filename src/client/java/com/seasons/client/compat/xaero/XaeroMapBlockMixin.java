package com.seasons.client.compat.xaero;

import com.seasons.client.compat.MapPixelAccess;
import com.seasons.client.compat.SeasonFreeMaps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;

/**
 * Cleans up map pixels saved earlier, right before Xaero colors them: seasonal snow becomes grass
 * and seasonal ice becomes water, and in snowy biomes snow and ice the seasons melted come back
 * ({@link SeasonFreeMaps#replacementForSaved}). Changing Xaero's region cache
 * key ({@link XaeroModSettingsMixin}) makes it recolor every saved region once, so this runs over
 * the whole existing map.
 */
@Pseudo
@Mixin(targets = "xaero.map.region.MapBlock", remap = false)
public abstract class XaeroMapBlockMixin {
    @Shadow public abstract ResourceKey<Biome> getBiome();

    @Shadow public abstract int getHeight();

    @Shadow public abstract int getTopHeight();

    @Shadow public abstract ArrayList<?> getOverlays();

    @Inject(method = "getPixelColour", at = @At("HEAD"))
    private void seasons$cleanSavedSeasonalCover(CallbackInfo ci) {
        if (!SeasonFreeMaps.enabled()) return;
        ResourceKey<Biome> biome = getBiome();
        if (biome == null) return;
        MapPixelAccess self = (MapPixelAccess) this;
        ArrayList<?> overlays = getOverlays();
        boolean open = overlays == null || overlays.isEmpty();
        BlockState replacement = SeasonFreeMaps.replacementForSaved(self.seasons$state(), biome, getHeight(), open);
        if (replacement != null) {
            self.seasons$setState(replacement);
            SeasonFreeMaps.CLEANED_SAVED_PIXELS.incrementAndGet();
        }
        if (overlays == null) return;
        for (Object overlay : overlays) {
            if (!(overlay instanceof MapPixelAccess layer)) continue;
            replacement = SeasonFreeMaps.replacementForSaved(layer.seasons$state(), biome, getTopHeight(), false);
            if (replacement != null) {
                layer.seasons$setState(replacement);
                SeasonFreeMaps.CLEANED_SAVED_PIXELS.incrementAndGet();
            }
        }
    }
}
