package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.option.ShaderPackOptions;
import net.methanium.veiled.client.atmosphere.IrisShaderOptionsAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.Iris", remap = false)
abstract class IrisSaveShaderOptionsMixin {
    @WrapOperation(method = "loadExternalShaderpack", at = @At(value = "INVOKE", target =
        "Lnet/irisshaders/iris/shaderpack/ShaderPack;getShaderPackOptions()Lnet/irisshaders/iris/shaderpack/option/ShaderPackOptions;"))
    private static ShaderPackOptions veiled$saveRequestedOptions(ShaderPack pack, Operation<ShaderPackOptions> effective) {
        if (pack instanceof IrisShaderOptionsAccess access && access.veiled$requestedShaderOptions() != null) {
            return access.veiled$requestedShaderOptions();
        }
        return effective.call(pack);
    }
}
