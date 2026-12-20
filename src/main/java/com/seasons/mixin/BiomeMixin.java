package com.seasons.mixin;

import com.seasons.season.SeasonCalendar;
import com.seasons.world.DryBiomes;
import com.seasons.world.Temperature;
import com.seasons.world.TemperatureBlend;
import com.seasons.world.VanillaClimate;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

/**
 * The single hook that drives most of the mod: every position-based temperature lookup gets the
 * current seasonal offset added, blended with the biomes around it ({@link TemperatureBlend}).
 * Vanilla then handles snowfall vs rain, water freezing, snow golem melting and worldgen snow on
 * its own.
 *
 * <p>The vanilla per-thread cache stores the unmodified value, so the offset is always current.
 * The Nether and End are left alone. Without a world to sample (worldgen threads), biomes
 * without precipitation (deserts) are left alone too, and the rest get their own offset unblended.
 */
@Mixin(Biome.class)
public abstract class BiomeMixin {
    @Shadow public abstract float getBaseTemperature();
    @Shadow public abstract boolean hasPrecipitation();

    @ModifyReturnValue(method = "getTemperature(Lnet/minecraft/core/BlockPos;I)F", at = @At("RETURN"))
    private float seasons$applySeasonalTemperature(float vanilla, BlockPos pos, int seaLevel) {
        if (!SeasonCalendar.isActive() || VanillaClimate.active()) return vanilla;
        Level level = TemperatureBlend.context();
        if (level != null && TemperatureBlend.radius() > 0 && Temperature.hasSeasons(level)) {
            // Every overworld biome blends with its neighbours, deserts included, so walking out
            // of a desert cools you gradually instead of all at once.
            return TemperatureBlend.apply(level, vanilla, getBaseTemperature(), pos);
        }
        // No world to sample (worldgen threads), or blending is off: this biome's season alone.
        return hasPrecipitation() ? TemperatureBlend.apply(null, vanilla, getBaseTemperature(), pos) : vanilla;
    }

    /** Deserts, savannas and badlands get rain too ({@link DryBiomes}). */
    @ModifyReturnValue(method = "hasPrecipitation", at = @At("RETURN"))
    private boolean seasons$rainInDryBiomes(boolean vanilla) {
        return vanilla || DryBiomes.rains();
    }

    /**
     * Rain or snow: instead of switching at exactly freezing, each column switches somewhere in a
     * band around it ({@link Temperature#snowLineOffset}), so the two mix near the snow line.
     * Falling snow on the client and settling snow on the server both come through here.
     */
    @WrapOperation(method = "getPrecipitationAt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;coldEnoughToSnow(Lnet/minecraft/core/BlockPos;I)Z"))
    private boolean seasons$blendSnowLine(Biome biome, BlockPos pos, int seaLevel, Operation<Boolean> original) {
        Level level = TemperatureBlend.context();
        if (!SeasonCalendar.isActive() || VanillaClimate.active() || level == null || !Temperature.hasSeasons(level)) return original.call(biome, pos, seaLevel);
        return Temperature.snowsAt(((BiomeAccessor) (Object) biome).seasons$getTemperature(pos, seaLevel), pos);
    }
}
