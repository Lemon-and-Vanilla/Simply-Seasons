package com.seasons.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Biome.class)
public interface BiomeAccessor {
    /** Position-aware temperature, including height falloff and the seasonal offset from {@link BiomeMixin}. */
    @Invoker("getTemperature")
    float seasons$getTemperature(BlockPos pos, int seaLevel);

    /** Vanilla's temperature here (height falloff, frozen-ocean noise), without the season. */
    @Invoker("getHeightAdjustedTemperature")
    float seasons$getVanillaTemperature(BlockPos pos, int seaLevel);
}
