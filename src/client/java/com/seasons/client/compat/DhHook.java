package com.seasons.client.compat;

import com.seibel.distanthorizons.api.DhApi;

/** The little of Distant Horizons' official API that {@link FarTerrain} uses. Only loaded when it's installed. */
final class DhHook {
    private DhHook() {}

    /**
     * Has Distant Horizons draw all its terrain again, from its saved copy. The old picture stays up
     * until the new one is ready. False if it isn't running yet.
     */
    static boolean redraw() {
        return DhApi.Delayed.renderProxy != null && DhApi.Delayed.renderProxy.reloadRenderDataCache().success;
    }

    /** How far it draws, in chunks, or 0 if it isn't running yet. */
    static int viewDistance() {
        return DhApi.Delayed.configs == null ? 0 : DhApi.Delayed.configs.graphics().chunkRenderDistance().getValue();
    }
}
