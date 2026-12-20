package com.seasons.client.mixin;

import com.seasons.client.SnowyLeafTint;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;

/**
 * Wraps every leaf block's tint sources in {@link SnowyLeafTint} as they're registered.
 *
 * <p>The wrapped tints are registered again through {@link BlockColors#register} rather than
 * swapped into the map behind its back. Sodium keeps its own copy of what's registered, and
 * for vanilla's biome-tinted leaves (oak, jungle, acacia, dark oak, mangrove) it uses its own
 * foliage colors unless a mod registers new ones. Going through {@code register} again is how
 * Sodium learns about the mod's tints, so autumn colors and frost show up with it too.
 */
@Mixin(BlockColors.class)
public abstract class BlockColorsMixin {
    @Shadow @Final private Map<Block, List<BlockTintSource>> sources;

    @Shadow public abstract void register(List<BlockTintSource> tints, Block... blocks);

    @Inject(method = "register", at = @At("TAIL"))
    private void seasons$wrapLeafTints(List<BlockTintSource> tints, Block[] blocks, CallbackInfo ci) {
        for (Block block : blocks) {
            if (!(block instanceof LeavesBlock)) continue;
            List<BlockTintSource> current = sources.get(block);
            if (current == null || current.stream().allMatch(t -> t instanceof SnowyLeafTint)) continue;
            // Runs this hook again, which then finds everything wrapped and stops.
            register(current.stream()
                    .map(t -> t instanceof SnowyLeafTint ? t : (BlockTintSource) new SnowyLeafTint(t, block))
                    .toList(), block);
        }
    }
}
