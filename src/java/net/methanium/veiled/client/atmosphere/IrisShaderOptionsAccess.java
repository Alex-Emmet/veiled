package net.methanium.veiled.client.atmosphere;

import java.util.Map;
import net.irisshaders.iris.shaderpack.option.ShaderPackOptions;

public interface IrisShaderOptionsAccess {
    ShaderPackOptions veiled$requestedShaderOptions();

    Map<String, String> veiled$shaderOptionFailures();
}
