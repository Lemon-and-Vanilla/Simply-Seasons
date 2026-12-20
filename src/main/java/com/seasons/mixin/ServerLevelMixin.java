package com.seasons.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.seasons.season.SeasonCalendar;
import com.seasons.world.SeasonalWorldTicker;
import com.seasons.world.SnowCatchUp;
import com.seasons.world.Temperature;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin {
    @Inject(method = "tickChunk", at = @At("TAIL"))
    private void seasons$tickSeasonalChanges(LevelChunk chunk, int randomTickSpeed, CallbackInfo ci) {
        ServerLevel level = (ServerLevel) (Object) this;
        SnowCatchUp.onTicked(level, chunk);
        SeasonalWorldTicker.tickChunk(level, chunk);
    }

    /**
     * Vanilla tops any full block of snow with another layer. At a snow ramp that would make the
     * climb too steep to walk, so with seasons on, stacking snow on snow is left to
     * {@link SeasonalWorldTicker}.
     */
    @WrapOperation(method = "tickPrecipitation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;shouldSnow(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"))
    private boolean seasons$noSnowOnSnow(Biome biome, LevelReader level, BlockPos pos, Operation<Boolean> original) {
        if (SeasonCalendar.isActive() && Temperature.hasSeasons((ServerLevel) (Object) this)
                && level.getBlockState(pos.below()).is(Blocks.SNOW)) return false;
        return original.call(biome, level, pos);
    }

    /**
     * Vanilla freezes water at one fixed pace whenever it's below freezing. With seasons on,
     * {@link SeasonalWorldTicker} does the freezing instead, faster the colder it is.
     */
    @WrapOperation(method = "tickPrecipitation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"))
    private boolean seasons$freezeAtSeasonalPace(Biome biome, LevelReader level, BlockPos pos, Operation<Boolean> original) {
        if (SeasonCalendar.isActive() && Temperature.hasSeasons((ServerLevel) (Object) this)) return false;
        return original.call(biome, level, pos);
    }
}
