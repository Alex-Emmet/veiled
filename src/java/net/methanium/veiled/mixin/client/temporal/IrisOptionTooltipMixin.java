package net.methanium.veiled.mixin.client.temporal;

import java.util.Optional;
import net.irisshaders.iris.Iris;
import net.methanium.veiled.client.atmosphere.IrisShaderOptionsAccess;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.gui.element.widget.BaseOptionElementWidget", remap = false)
abstract class IrisOptionTooltipMixin {
    @Shadow public abstract String getCommentKey();

    @Inject(method = "getCommentBody", at = @At("RETURN"), cancellable = true)
    private void veiled$showFallback(CallbackInfoReturnable<Optional<Component>> result) {
        String key = getCommentKey();
        if (key == null || !key.startsWith("option.") || !key.endsWith(".comment")) return;

        var pack = Iris.getCurrentPack().orElse(null);
        if (!(pack instanceof IrisShaderOptionsAccess access)) return;

        String option = key.substring("option.".length(), key.length() - ".comment".length());
        String reason = access.veiled$shaderOptionFailures().get(option);
        if (reason == null) return;

        var tooltip = result.getReturnValue().map(body -> body.copy().append("\n")).orElseGet(Component::empty);
        tooltip.append(Component.translatable("veiled.shader.unavailable", reason));
        result.setReturnValue(Optional.of(tooltip));
    }
}
