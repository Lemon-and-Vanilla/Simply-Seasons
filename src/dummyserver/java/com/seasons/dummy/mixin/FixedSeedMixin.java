package com.seasons.dummy.mixin;

import net.minecraft.world.level.levelgen.WorldOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.OptionalLong;

/** The same world every run, whatever server.properties says, or the timings couldn't be compared. */
@Mixin(WorldOptions.class)
abstract class FixedSeedMixin {
    @Inject(method = "parseSeed", at = @At("HEAD"), cancellable = true)
    private static void seasonsDummy$fixedSeed(String text, CallbackInfoReturnable<OptionalLong> cir) {
        cir.setReturnValue(OptionalLong.of(Long.getLong("dummy.seed", 3L)));
    }
}
