package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gui.element.ShaderPackSelectionList;
import net.irisshaders.iris.gui.element.screen.IrisButton;
import net.irisshaders.iris.gui.screen.ShaderPackScreen;
import net.irisshaders.iris.uniforms.transforms.SmoothedFloat;
import net.methanium.veiled.client.atmosphere.IrisShaderOptionsAccess;
import net.methanium.veiled.client.atmosphere.IrisStructuralSettings;
import net.methanium.veiled.client.atmosphere.RendererAppearanceScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(value = ShaderPackScreen.class, remap = false)
abstract class IrisRendererSettingsMixin extends Screen {
    @Shadow private boolean guiHidden;
    @Shadow @Final public SmoothedFloat buttonTransition;

    @Shadow private ShaderPackSelectionList shaderPackList;
    @Shadow private Button screenSwitchButton;

    protected IrisRendererSettingsMixin(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void veiled$addAppearance(CallbackInfo callback) {
        if (guiHidden || !veiled$hostSettings()) return;

        var folder = ((ShaderPackScreen) (Object) this).getBottomRowOption();
        int left = folder.getX();
        int gap = 4;
        int buttonWidth = (screenSwitchButton.getX() + screenSwitchButton.getWidth() - left - 2 * gap) / 3;
        folder.setWidth(buttonWidth);
        screenSwitchButton.setX(left + 2 * (buttonWidth + gap));
        screenSwitchButton.setWidth(buttonWidth);

        addRenderableWidget(IrisButton.iris$builder(Component.translatable("screen.veiled.renderer.appearance"),
            button -> minecraft.gui.setScreen(new RendererAppearanceScreen(this)), buttonTransition)
            .bounds(left + buttonWidth + gap, folder.getY(), buttonWidth, folder.getHeight()).build());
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
        return veiled$hostSettings() && shaderPackList.getTopButtonRow().shadersEnabled
            && Iris.getIrisConfig().areShadersEnabled()
            && shaderPackList.getSelected() instanceof ShaderPackSelectionList.ShaderPackEntry selected
            && selected.getPackName().equals(Iris.getCurrentPackName());
    }

    @Unique
    private static boolean veiled$hostSettings() {
        return !Iris.isFallback() && Iris.getCurrentPack().orElse(null) instanceof IrisShaderOptionsAccess options
            && options.veiled$hostSettings();
    }
}
