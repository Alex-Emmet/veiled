package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.option.ShaderPackOptions;
import net.methanium.veiled.client.atmosphere.IrisShaderOptionsAccess;
import net.methanium.veiled.client.atmosphere.IrisStructuralSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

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

    @WrapOperation(method = "loadExternalShaderpack", at = @At(value = "INVOKE", target =
        "Lnet/irisshaders/iris/Iris;tryUpdateConfigPropertiesFile(Ljava/nio/file/Path;Ljava/util/Properties;)V"))
    private static void veiled$waitForUsableFrame(Path path, Properties options, Operation<Void> original) {
        if (!IrisStructuralSettings.deferSave(path, options)) {
            original.call(path, options);
        }
    }

    @WrapOperation(method = "loadExternalShaderpack", at = @At(value = "INVOKE", target =
        "Lnet/irisshaders/iris/Iris;tryReadConfigProperties(Ljava/nio/file/Path;)Ljava/util/Optional;"))
    private static Optional<Properties> veiled$recordOptionsReadFailure(Path path, Operation<Optional<Properties>> original) {
        try {
            var options = original.call(path);
            if (options.isEmpty()) IrisStructuralSettings.recordLoadFailure(new IOException("Could not read " + path));
            return options.map(values -> IrisStructuralSettings.reloadOptions(path, values));
        } catch (IllegalArgumentException | SecurityException failure) {
            if (!IrisStructuralSettings.recordLoadFailure(failure)) throw failure;
            return Optional.empty();
        }
    }

    @Inject(method = "handleException", at = @At("HEAD"))
    private static void veiled$recordSettingsFailure(Exception failure, CallbackInfo callback) {
        IrisStructuralSettings.recordLoadFailure(failure);
    }
}
