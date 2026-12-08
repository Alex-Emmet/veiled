package net.methanium.veiled.mixin.compat;

import net.methanium.veiled.compat.IrisAdapterCompatibility;

public final class IrisAdapterMixinPlugin extends CompatibilityMixinPlugin {
    private boolean enabled;

    @Override public void onLoad(String mixinPackage) {
        enabled = IrisAdapterCompatibility.supported();
    }

    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return enabled;
    }
}
