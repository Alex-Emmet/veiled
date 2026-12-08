package net.methanium.veiled.client.atmosphere;

import java.util.Map;
import net.irisshaders.iris.Iris;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame.TransparencyMode;
import net.methanium.veiled.client.atmosphere.temporal.IrisTemporalTargets;
import net.methanium.veiled.compat.IrisAdapterCompatibility;
import net.minecraft.client.Minecraft;

public record ShaderRuntimeDiagnostics(boolean valid, long pipelineSerial, long viewSerial, int frameIndex,
                                       int rendererAbi, int opticalEpoch, Map<String, String> effectiveOptions,
                                       Map<String, String> disableReasons, boolean taaActive,
                                       boolean reflectionTargetsReady, boolean fogTargetsReady,
                                       TransparencyMode transparencyMode) {
    public static final ShaderRuntimeDiagnostics INVALID = new ShaderRuntimeDiagnostics(
        false, 0, 0, -1, 0, 0, Map.of(), Map.of(), false, false, false, null);

    public ShaderRuntimeDiagnostics {
        effectiveOptions = Map.copyOf(effectiveOptions);
        disableReasons = Map.copyOf(disableReasons);
    }

    public static ShaderRuntimeDiagnostics current() {
        if (!Minecraft.getInstance().isSameThread()) {
            throw new IllegalStateException("Shader diagnostics require the client thread");
        }
        return IrisAdapterCompatibility.supported()
                && Iris.getCurrentPack().isPresent()
                && Iris.getPipelineManager().getPipelineNullable() instanceof IrisTemporalTargets targets
            ? targets.veiled$runtimeDiagnostics() : INVALID;
    }
}
