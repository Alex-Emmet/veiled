#ifndef VEILED_ATMOSPHERE_IMMERSION_GLSL
#define VEILED_ATMOSPHERE_IMMERSION_GLSL

#include "/lib/atmosphere/environment.glsl"
#include "/lib/pipeline/coordinates.glsl"

bool isImmersed() {
    return isEyeInWater >= 1 && isEyeInWater <= 3;
}

float immersionTransmittance(vec3 pointView) {
    if (isEyeInWater == 1) {
        float extinction = 0.065 * (UNDERWATER_FOG_STRENGTH / 100.0);
        return exp(-extinction * length(pointView));
    }

    vec3 delta = mat3(gbufferModelViewInverse) * pointView;
    float distance = fogShape != 0 ? max(length(delta.xz), abs(delta.y)) : length(delta);
    if (fogEnd <= fogStart) return distance < fogStart ? 1.0 : 0.0;
    return 1.0 - smoothstep(fogStart, fogEnd, distance);
}

#endif
