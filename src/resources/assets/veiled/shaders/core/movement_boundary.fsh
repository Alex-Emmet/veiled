#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>
#include <veiled:boundary_mask.glsl>
#include <veiled:temporal_frame.glsl>
#include <veiled:guidance_appearance.glsl>

uniform sampler2D Sampler0;

layout(std140) uniform BoundaryInfo {
    vec4 BoundaryTint;
    vec4 ViewportPx;
    // Body box in the mesh's local frame; w holds the near fade distance and the far distance scale.
    vec4 BodyMin;
    vec4 BodyMax;
    // Inner and outer peripheral radii, destination guidance, then texture contrast.
    vec4 MaskShape;
    // Where the guidance line passes through, in the mesh's local frame, and how visible it is there.
    vec4 Crossings[4];
};

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec3 surfaceLocal;
// Each wall's far fade distance as a fraction of BodyMax.w.
layout(location = 2) in float farFraction;
// One for walls that fade upward from the player's feet.
layout(location = 3) in float heightFade;
// The wall itself, the crease glow on it, or the fold on the terrain it touches.
layout(location = 4) flat in int part;
// Offset from the crease in crease widths. A fold has its distance in fold widths, then how squarely it faces along the wall.
layout(location = 5) in vec2 creaseOffset;

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

void main() {
    // The full mask applies before every branch, so the clear center never reaches transmittance or depth bounds.
    float fadeHeight = MaskShape.z > 0.0 ? 2.5 : 1.5;
    float heightMask = 1.0 - heightFade * smoothstep(BodyMin.y, BodyMin.y + fadeHeight, surfaceLocal.y);
    float proximity = veiledBoundaryProximity(surfaceLocal, BodyMin.xyz, BodyMax.xyz, BodyMin.w, farFraction * BodyMax.w);
    if (MaskShape.z > 0.0) {
        vec2 horizontalGap = max(max(BodyMin.xz - surfaceLocal.xz, surfaceLocal.xz - BodyMax.xz), vec2(0.0));
        proximity *= smoothstep(0.0, 0.5, length(horizontalGap));
    }
    vec2 pixel = gl_FragCoord.xy;
#ifdef VEILED_GUIDANCE_TEMPORAL
    pixel -= TemporalJitter.zw;
#endif
    float peripheral = veiledPeripheralMask(pixel, ViewportPx, MaskShape.x, MaskShape.y);
    // A crossing shows through the clear center and above the height fade, because the line runs over the player's head.
    float shown = clamp(proximity, 0.0, 1.0) * peripheral * heightMask;
    for (int i = 0; i < 4; i++) {
        if (Crossings[i].w <= 0.0) continue;
        vec3 gap = surfaceLocal - Crossings[i].xyz;
        // Other walls show a tall patch down to the ground. Above a wall that fades from the feet, a small one leaves its lower part alone.
        gap.y *= mix(0.55, 1.0, heightFade);
        float radius = mix(2.2, 1.1, heightFade);
        shown = max(shown, Crossings[i].w * (1.0 - smoothstep(0.2 * radius, radius, length(gap))));
    }
    if (shown <= 0.0) {
        discard;
    }

    vec4 surface = veiledGuidancePattern(Sampler0, texCoord0, BoundaryTint, MaskShape.w);
    float glow = 0.0;
    if (part == BOUNDARY_CREASE) {
        surface.a = 0.0;
        glow = veiledCreaseGlow(length(creaseOffset) * CREASE_WIDTH, CREASE_WIDTH);
    } else if (part == BOUNDARY_FOLD) {
        surface.a *= 0.65 * pow(max(1.0 - creaseOffset.x, 0.0), 1.5) * creaseOffset.y;
        glow = veiledCreaseGlow(creaseOffset.x * FOLD_WIDTH, FOLD_WIDTH) * creaseOffset.y;
    }
    glow *= BoundaryTint.a;
    surface.rgb = mix(surface.rgb, BoundaryTint.rgb, glow);
    surface.a += glow * (1.0 - surface.a);

    surface.a *= shown;
    if (surface.a <= 0.0) {
        discard;
    }

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, surface.a);
    #elif defined(VEILED_GUIDANCE_MASK)
    fragColor = vec4(1.0);
    #elif defined(OIT_ACCUMULATE)
    fragColor = sampleColorForAccumulation(surface);
    #else
    fragColor = surface;
    #endif
}
