package com.seasons.client.compat;

import net.minecraft.world.level.block.state.BlockState;

/** Added to Xaero's map pixels (the base block and the see-through layers above it). */
public interface MapPixelAccess {
    BlockState seasons$state();

    void seasons$setState(BlockState state);
}
