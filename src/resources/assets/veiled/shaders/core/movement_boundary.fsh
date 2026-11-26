#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>
#include <veiled:boundary_mask.glsl>
#include <veiled:guidance_appearance.glsl>

uniform sampler2D Sampler0;

layout(std140) uniform BoundaryInfo {
    vec4 BoundaryTint;
    vec4 ViewportPx;
    // Body box in the mesh's local frame; w holds the near fade distance and the far distance scale.
    vec4 BodyMin;
    vec4 BodyMax;
    // Inner and outer peripheral radii, activation, then texture contrast.
    vec4 MaskShape;
};

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec3 surfaceLocal;
// Each wall's far fade distance as a fraction of BodyMax.w.
layout(location = 2) in float farFraction;
// One for walls that fade out between the feet and eye height.
layout(location = 3) in float heightFade;

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

void main() {
    // The full mask applies before every branch, so the clear center never reaches transmittance or depth bounds.
    float proximity = veiledBoundaryProximity(surfaceLocal, BodyMin.xyz, BodyMax.xyz, BodyMin.w, farFraction * BodyMax.w)
        * (1.0 - heightFade * smoothstep(BodyMin.y, BodyMin.y + 1.5, surfaceLocal.y));
    float peripheral = veiledPeripheralMask(gl_FragCoord.xy, ViewportPx, MaskShape.x, MaskShape.y);
    vec4 surface = veiledGuidancePattern(Sampler0, texCoord0, BoundaryTint, MaskShape.w);
    surface.a = surface.a * clamp(proximity, 0.0, 1.0) * clamp(MaskShape.z, 0.0, 1.0) * peripheral;
    if (surface.a <= 0.0) {
        discard;
    }

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, surface.a);
    #elif defined(OIT_ACCUMULATE)
    fragColor = sampleColorForAccumulation(surface);
    #else
    fragColor = surface;
    #endif
}
