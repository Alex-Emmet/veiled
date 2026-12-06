#ifndef VEILED_CARRIED_LIGHTING_GLSL
#define VEILED_CARRIED_LIGHTING_GLSL

#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
#define VEILED_CARRIED_LIGHTING_ACTIVE
uniform sampler2D colortex25;
#elif defined(VEILED_DIRECT_LIGHT_HISTORY_ACTIVE)
#define VEILED_CARRIED_LIGHTING_ACTIVE
uniform sampler2D colortex27;
#endif
#ifdef VEILED_CARRIED_LIGHTING_ACTIVE
#include "/lib/lighting/optical_history_ready.glsl"
#endif

vec4 veiledCarriedLighting(ivec2 pixel) {
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
    if (veiledOpticalHistoryTargetsReady) return texelFetch(colortex25, pixel, 0);
#elif defined(VEILED_DIRECT_LIGHT_HISTORY_ACTIVE)
    if (veiledOpticalHistoryTargetsReady) return texelFetch(colortex27, pixel, 0);
#endif
    return vec4(0.0);
}

#endif
