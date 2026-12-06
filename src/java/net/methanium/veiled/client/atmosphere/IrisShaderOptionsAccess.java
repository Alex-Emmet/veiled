package net.methanium.veiled.client.atmosphere;

import java.util.Map;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.shaderpack.option.ShaderPackOptions;

public interface IrisShaderOptionsAccess {
    static boolean hasActiveHostSettings() {
        return !Iris.isFallback() && Iris.getCurrentPack().orElse(null) instanceof IrisShaderOptionsAccess options
            && options.veiled$hostSettings();
    }

    boolean veiled$hostSettings();

    ShaderPackOptions veiled$requestedShaderOptions();

    Map<String, String> veiled$shaderOptionFailures();
}
