package com.seasons.client.mixin;

import com.seasons.client.BlizzardVisuals;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import java.util.List;

/**
 * Blizzard snowfall. Vanilla draws falling snow as one textured column per block around the
 * camera, scrolling the texture down slowly. In a blizzard each column scrolls faster and drifts
 * sideways, and a second, offset copy of every column doubles the number of flakes.
 */
@Mixin(WeatherEffectRenderer.class)
public abstract class WeatherEffectRendererMixin {
    @Unique private boolean seasons$blizzard;

    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void seasons$checkBlizzard(ClientLevel level, float partialTick, Vec3 camera, WeatherRenderState state,
                                       CallbackInfo ci) {
        seasons$blizzard = BlizzardVisuals.active(level, partialTick);
    }

    @ModifyReturnValue(method = "createSnowColumnInstance", at = @At("RETURN"))
    private WeatherEffectRenderer.ColumnInstance seasons$blizzardSnow(WeatherEffectRenderer.ColumnInstance c,
            RandomSource random, long gameTime, int x, int bottomY, int topY, int z, int lightCoords, float partialTick) {
        if (!seasons$blizzard) return c;
        float t = ((gameTime & 511L) + partialTick) / 512f;
        return new WeatherEffectRenderer.ColumnInstance(c.x(), c.z(), c.bottomY(), c.topY(),
                c.uOffset() + BlizzardVisuals.WIND * t, c.vOffset() - BlizzardVisuals.EXTRA_FALL * t, c.lightCoords());
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void seasons$doubleFlakes(ClientLevel level, float partialTick, Vec3 camera, WeatherRenderState state,
                                      CallbackInfo ci) {
        if (!seasons$blizzard) return;
        List<WeatherEffectRenderer.ColumnInstance> snow = state.snowColumns;
        int n = snow.size();
        for (int i = 0; i < n; i++) {
            WeatherEffectRenderer.ColumnInstance c = snow.get(i);
            // Half a texture across and a bit down, so the second layer's flakes fall between the first's.
            snow.add(new WeatherEffectRenderer.ColumnInstance(c.x(), c.z(), c.bottomY(), c.topY(),
                    c.uOffset() + 0.5f, c.vOffset() + 0.37f, c.lightCoords()));
        }
    }
}
