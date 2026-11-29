package net.methanium.veiled.mixin.client.atmosphere;

import com.mojang.logging.LogUtils;
import net.irisshaders.iris.gl.uniform.UniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.shaderpack.properties.PackDirectives;
import net.irisshaders.iris.uniforms.FrameUpdateNotifier;
import net.methanium.veiled.client.atmosphere.ClientLanternProxy;
import net.methanium.veiled.client.atmosphere.ClientShaderAtmosphere;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.methanium.veiled.client.atmosphere.temporal.ClientTemporalFrame;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CommonUniforms", remap = false)
abstract class IrisAtmosphereUniformMixin {
    @Unique
    private static boolean veiled$loggedRegistration;

    @Inject(method = "generalCommonUniforms(Lnet/irisshaders/iris/gl/uniform/UniformHolder;Lnet/irisshaders/iris/uniforms/FrameUpdateNotifier;Lnet/irisshaders/iris/shaderpack/properties/PackDirectives;)V",
        at = @At("TAIL"), require = 0)
    private static void veiled$registerAtmosphere(UniformHolder uniforms, FrameUpdateNotifier notifier,
            PackDirectives directives, CallbackInfo callback) {
        uniforms.uniform2f(UniformUpdateFrequency.PER_FRAME, "veiledAtmosphere", ClientShaderAtmosphere::uniform);
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "veiledCloudScale", ClientShaderAtmosphere::cloudScale);
        uniforms.uniform2f(UniformUpdateFrequency.PER_FRAME, "veiledRenderEpoch", ClientShaderHistory::uniform);
        uniforms.uniform1i(UniformUpdateFrequency.ONCE, "veiledRendererAbi", () -> RendererContract.ABI);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "veiledHeldLanternProxyHands", ClientLanternProxy::proxyHands);
        uniforms.uniform2f(UniformUpdateFrequency.PER_FRAME, "veiledCloudShapeEpoch", ClientShaderHistory::cloudShapeEpoch);
        uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, "veiledTaaJitterUv", () -> ClientTemporalFrame.current().jitter());
        uniforms.uniform2f(UniformUpdateFrequency.PER_FRAME, "veiledTaaEpoch", () -> ClientTemporalFrame.current().epoch());
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledTaaView", () -> ClientTemporalFrame.current().active());
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledTaaConsecutive", () -> ClientTemporalFrame.current().consecutive());
        uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "veiledInteractiveView",
            () -> ClientTemporalFrame.current().interactive());
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "veiledCasterDistance",
            () -> ClientTemporalFrame.current().shadowCoverage());
        if (!veiled$loggedRegistration) {
            veiled$loggedRegistration = true;
            LogUtils.getLogger().info("Registered Veiled atmosphere and history uniforms with Iris");
        }
    }
}
