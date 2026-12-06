package net.methanium.veiled.mixin.client.atmosphere.settings;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.ArrayList;
import java.util.List;
import net.irisshaders.iris.gui.element.ShaderPackOptionList;
import net.irisshaders.iris.gui.element.widget.AbstractElementWidget;
import net.irisshaders.iris.gui.element.widget.LinkElementWidget;
import net.irisshaders.iris.gui.element.widget.OptionMenuConstructor;
import net.irisshaders.iris.gui.screen.ShaderPackScreen;
import net.irisshaders.iris.shaderpack.option.menu.OptionMenuLinkElement;
import net.methanium.veiled.client.atmosphere.IrisShaderOptionsAccess;
import net.methanium.veiled.client.atmosphere.RendererAppearanceScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(value = OptionMenuConstructor.class, remap = false)
abstract class IrisAppearanceOptionMixin {
    @WrapOperation(method = "constructAndApplyToScreen", at = @At(value = "INVOKE",
        target = "Lnet/irisshaders/iris/gui/element/ShaderPackOptionList;addWidgets(ILjava/util/List;)V"))
    private static void veiled$addAppearance(ShaderPackOptionList list, int columns, List<AbstractElementWidget<?>> widgets,
            Operation<Void> original, @Local(argsOnly = true) ShaderPackScreen screen) {
        var navigation = list.getNavigation();
        if (navigation.getCurrentScreen() == null && IrisShaderOptionsAccess.hasActiveHostSettings()) {
            var appearance = new LinkElementWidget(new OptionMenuLinkElement(RendererAppearanceScreen.IRIS_SCREEN_ID));
            appearance.init(screen, navigation);
            widgets = new ArrayList<>(widgets);
            widgets.add(appearance);
        }
        original.call(list, columns, widgets);
    }
}
