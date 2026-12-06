package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gui.element.ShaderPackSelectionList;
import net.irisshaders.iris.gui.screen.ShaderPackScreen;
import net.methanium.veiled.client.atmosphere.IrisShaderOptionsAccess;
import net.methanium.veiled.client.atmosphere.IrisStructuralSettings;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(value = ShaderPackScreen.class, remap = false)
abstract class IrisRendererSettingsMixin extends Screen {
    @Shadow private ShaderPackSelectionList shaderPackList;

    protected IrisRendererSettingsMixin(Component title) {
        super(title);
    }

    @WrapMethod(method = "applyChanges")
    private void veiled$preserveDraft(Operation<Void> original) {
        if (veiled$sameHostPack() && (Iris.shouldResetShaderPackOptionsOnNextReload() || !Iris.getShaderPackOptionQueue().isEmpty())) {
            IrisStructuralSettings.apply((ShaderPackScreen) (Object) this, original::call);
        } else {
            original.call();
        }
    }

    @WrapOperation(method = "lambda$init$1", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/gui/screen/ShaderPackScreen;applyChanges()V"))
    private void veiled$retryRejectedOptions(ShaderPackScreen screen, Operation<Void> original) {
        if (veiled$sameHostPack()) IrisStructuralSettings.retry(screen);
        original.call(screen);
    }

    @Unique
    private boolean veiled$sameHostPack() {
        return IrisShaderOptionsAccess.hasActiveHostSettings() && shaderPackList.getTopButtonRow().shadersEnabled
            && Iris.getIrisConfig().areShadersEnabled()
            && shaderPackList.getSelected() instanceof ShaderPackSelectionList.ShaderPackEntry selected
            && selected.getPackName().equals(Iris.getCurrentPackName());
    }
}
