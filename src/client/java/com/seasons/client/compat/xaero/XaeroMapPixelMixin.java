package com.seasons.client.compat.xaero;

import com.seasons.client.compat.MapPixelAccess;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

@Pseudo
@Mixin(targets = "xaero.map.region.MapPixel", remap = false)
public abstract class XaeroMapPixelMixin implements MapPixelAccess {
    @Shadow public abstract BlockState getState();

    @Shadow public abstract void setState(BlockState state);

    @Override
    public BlockState seasons$state() {
        return getState();
    }

    @Override
    public void seasons$setState(BlockState state) {
        setState(state);
    }
}
