#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:oit.glsl>
#include <veiled:guidance_appearance.glsl>
#include <veiled:navigation_info.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec3 surfaceLocal;
layout(location = 2) in float routeDistance;

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

void main() {
    vec3 delta = surfaceLocal - PlayerAndProgress.xyz;
    bool ring = Shape.x > 0.0;
    if (ring) {
        delta.y = 0.0;
    } else if (routeDistance < PlayerAndProgress.w || routeDistance > Shape.w) {
        discard;
    }
    if (dot(delta, delta) > Pattern.w * Pattern.w) {
        discard;
    }

    vec4 surface = veiledGuidancePattern(Sampler0, texCoord0, NavigationTint, Pattern.z);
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
