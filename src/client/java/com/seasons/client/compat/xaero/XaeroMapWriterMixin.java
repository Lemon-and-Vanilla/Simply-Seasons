package com.seasons.client.compat.xaero;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.seasons.client.compat.SeasonFreeMaps;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Xaero's map writer walks each column down from the top and keeps the first block it can draw.
 * Seasonal snow and ice are passed over like air, so the map shows the ground or water below.
 */
@Pseudo
@Mixin(targets = "xaero.map.MapWriter", remap = false)
public abstract class XaeroMapWriterMixin {
    @Shadow @Final private BlockPos.MutableBlockPos mutableGlobalPos;

    /**
     * In snowy biomes and on high peaks, the map sees vanilla's snow and ice even where the
     * seasons have melted them, so those areas look the same whatever time of year they're mapped.
     */
    @WrapOperation(method = "loadPixel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/LevelChunk;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState seasons$vanillaCover(LevelChunk chunk, BlockPos pos, Operation<BlockState> original,
                                            @Local(argsOnly = true) Level level) {
        return SeasonFreeMaps.withVanillaCover(level, chunk, pos, original.call(chunk, pos));
    }

    /** Grass under seasonal snow is mapped as plain grass (snowy grass has no grass color on maps). */
    @ModifyExpressionValue(method = "loadPixel", at = @At(value = "INVOKE",
            target = "Lxaero/map/MapWriter;unpackFramedBlocks(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState seasons$plainGround(BlockState state, @Local(argsOnly = true) Level level) {
        return SeasonFreeMaps.withoutSeasonalSnowyLook(level, state, mutableGlobalPos);
    }

    @Inject(method = "loadPixelHelp", at = @At("HEAD"), cancellable = true)
    private void seasons$skipSeasonalCover(CallbackInfoReturnable<Boolean> cir,
                                           @Local(argsOnly = true) Level level,
                                           @Local(argsOnly = true) BlockState state,
                                           @Local(argsOnly = true) LevelChunk chunk,
                                           @Local(argsOnly = true, ordinal = 0) int insideX,
                                           @Local(argsOnly = true, ordinal = 1) int insideZ,
                                           @Local(argsOnly = true, ordinal = 2) int y) {
        if (!state.is(Blocks.SNOW) && !state.is(Blocks.ICE)) return;
        BlockPos pos = new BlockPos(chunk.getPos().getMinBlockX() + insideX, y, chunk.getPos().getMinBlockZ() + insideZ);
        if (SeasonFreeMaps.seasonalCover(level, state, pos)) {
            SeasonFreeMaps.HIDDEN_WHILE_MAPPING.incrementAndGet();
            cir.setReturnValue(false);
        }
    }
}
