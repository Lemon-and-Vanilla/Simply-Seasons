package com.seasons.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SpreadingSnowyBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vanilla only lets grass (and mycelium) survive under a single snow layer; deeper snow blocks
 * light and the grass decays to dirt. With seasonal snow piling up several layers, that would
 * leave bald dirt patches every spring, so grass stays dormant-but-alive under any depth of snow.
 */
@Mixin(SpreadingSnowyBlock.class)
public abstract class SpreadingSnowyBlockMixin {
    @Inject(method = "canStayAlive", at = @At("HEAD"), cancellable = true)
    private static void seasons$surviveUnderSnow(BlockState state, LevelReader level, BlockPos pos,
                                                 CallbackInfoReturnable<Boolean> cir) {
        if (level.getBlockState(pos.above()).is(Blocks.SNOW)) cir.setReturnValue(true);
    }
}
