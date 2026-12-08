package net.methanium.veiled.infrastructure.compat;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.launch.MixinInitialisationError;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

public final class IrisMixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
        var loader = FabricLoader.getInstance();
        Optional<String> version = loader.getEnvironmentType() == EnvType.CLIENT
            ? loader.getModContainer("iris").map(mod -> mod.getMetadata().getVersion().getFriendlyString())
            : Optional.empty();
        if (IrisAdapterPolicy.initialize(version) == IrisAdapterPolicy.Selection.UNSUPPORTED) {
            // Mixin catches Exceptions during config selection and continues startup.
            throw new MixinInitialisationError("Veiled's Iris adapter requires Iris "
                + IrisAdapterPolicy.SUPPORTED_FRIENDLY_VERSION + ", installed " + version.orElseThrow());
        }
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return IrisAdapterPolicy.isPinned();
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
