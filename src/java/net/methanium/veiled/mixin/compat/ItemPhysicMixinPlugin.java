package net.methanium.veiled.mixin.compat;

import net.fabricmc.loader.api.FabricLoader;

public final class ItemPhysicMixinPlugin extends CompatibilityMixinPlugin {
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return FabricLoader.getInstance().isModLoaded("itemphysic");
    }
}
