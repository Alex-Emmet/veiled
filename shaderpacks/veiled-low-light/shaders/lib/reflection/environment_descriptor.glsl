#ifndef VEILED_REFLECTION_ENVIRONMENT_DESCRIPTOR_GLSL
#define VEILED_REFLECTION_ENVIRONMENT_DESCRIPTOR_GLSL

#include "/lib/atmosphere.glsl"
#include "/lib/atmosphere/sky.glsl"
#ifdef VEILED_VISIBLE_CLOUDS
#include "/lib/clouds.glsl"
#include "/lib/cloud/generation.glsl"
#endif

vec2 veiledExactClockLimbs(int value) {
    uint bits = uint(value);
    return vec2(float(bits & 0xffffu), float(bits >> 16u));
}

vec4 veiledEnvironmentDescriptor(int index) {
    if (index == 3) return vec4(worldDirectionFromView(sunPosition), sunAngle);
    if (index == 4) return vec4(worldDirectionFromView(moonPosition), float(currentMoonPhase()));
    if (index == 5) return vec4(skyColor, rainStrength);
    if (index == 6) return vec4(fogColor, far);
    if (index == 7) {
#ifdef VEILED_VISIBLE_CLOUDS
        return vec4(veiledAtmosphere, veiledCloudScale, cloudHeight);
#else
        return vec4(veiledAtmosphere, 0.0, 0.0);
#endif
    }
    return vec4(veiledExactClockLimbs(worldDay), veiledExactClockLimbs(worldTime));
}

bool veiledPreviousEnvironmentMatches() {
#ifdef VEILED_VISIBLE_CLOUDS
    if (any(notEqual(texelFetch(colortex16, ivec2(2, 0), 0).xy, veiledCloudShapeEpoch))) return false;
#endif
    for (int index = 3; index <= int(VEILED_REFLECTION_CLOCK_TEXEL); ++index) {
        vec4 old = texelFetch(colortex16, ivec2(index, 0), 0);
        if (!finiteVector(old) || any(notEqual(old, veiledEnvironmentDescriptor(index)))) return false;
    }
    return true;
}

#endif
