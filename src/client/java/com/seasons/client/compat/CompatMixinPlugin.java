package com.seasons.client.compat;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Applies the hooks into Xaero's World Map and Distant Horizons only when that mod is installed. */
public final class CompatMixinPlugin implements IMixinConfigPlugin {
    private boolean installed;

    @Override
    public void onLoad(String mixinPackage) {
        installed = FabricLoader.getInstance().isModLoaded(mixinPackage.endsWith(".dh") ? "distanthorizons" : "xaeroworldmap");
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) { return installed; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
