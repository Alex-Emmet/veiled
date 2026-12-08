package net.methanium.veiled.client.atmosphere.temporal;

import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;
import net.methanium.veiled.client.atmosphere.ShaderRuntimeDiagnostics;

public interface IrisTemporalTargets {
    GlFramebuffer veiled$guidanceMask();
    ActorTemporalFrame veiled$actorMotion();
    ShaderRuntimeDiagnostics veiled$runtimeDiagnostics();
}
