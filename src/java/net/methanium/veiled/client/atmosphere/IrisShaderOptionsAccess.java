package net.methanium.veiled.client.atmosphere;

import java.util.Map;
import net.irisshaders.iris.shaderpack.option.ShaderPackOptions;

public interface IrisShaderOptionsAccess {
    boolean veiled$hostSettings();

    ShaderPackOptions veiled$requestedShaderOptions();

    Map<String, String> veiled$shaderOptionFailures();
}
