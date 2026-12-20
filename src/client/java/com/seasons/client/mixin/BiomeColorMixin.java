package com.seasons.client.mixin;

import com.seasons.client.SeasonColors;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Biome.class)
public abstract class BiomeColorMixin {
    @ModifyReturnValue(method = "getGrassColor", at = @At("RETURN"))
    private int seasons$tintGrass(int color, double x, double z) {
        return SeasonColors.tintGrass(color, x, z);
    }

    @ModifyReturnValue(method = "getFoliageColor", at = @At("RETURN"))
    private int seasons$tintFoliage(int color) {
        return SeasonColors.tintFoliage(color);
    }
}
