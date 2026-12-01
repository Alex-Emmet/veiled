package net.methanium.veiled.client.atmosphere.temporal;

import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;

public interface IrisTemporalTargets {
    GlFramebuffer veiled$guidanceMask();
    ActorTemporalFrame veiled$actorMotion();
}
