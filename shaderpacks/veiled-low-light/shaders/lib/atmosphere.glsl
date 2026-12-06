#ifndef VEILED_ATMOSPHERE_GLSL
#define VEILED_ATMOSPHERE_GLSL

#include "/lib/pipeline/features.glsl"
#include "/lib/pipeline/camera_position.glsl"
#include "/lib/skylight.glsl"

uniform vec2 veiledAtmosphere;
uniform ivec2 eyeBrightnessSmooth;
uniform mat4 gbufferModelViewInverse;
uniform int worldTime;
uniform int worldDay;

float cloudPresentationMultiplier() {
#ifdef VEILED_HOST_BUILD
    return 1.0;
#else
    return float(CLOUD_OPACITY) / 100.0;
#endif
}

float dailyAtmosphereOffset(uint day, uint salt) {
    uint seed = day + salt;
    seed = (seed ^ (seed >> 16u)) * 0x7feb352du;
    seed = (seed ^ (seed >> 15u)) * 0x846ca68bu;
    seed ^= seed >> 16u;
    return float(seed & 65535u) / 32767.5 - 1.0;
}

float dailyDensity(float base, float variation, uint salt) {
    float range = min(variation, min(base, 1.0 - base));
    uint day = uint(worldDay);
    float overnight = smoothstep(21000.0, 24000.0, float(worldTime));
    return base + range * mix(dailyAtmosphereOffset(day, salt),
        dailyAtmosphereOffset(day + 1u, salt), overnight);
}

float cameraSkylight() {
    return clamp(float(eyeBrightnessSmooth.y) / 240.0, 0.0, 1.0);
}

float fogExtinction() {
    float density = veiledAtmosphere.x > 0.0 ? veiledAtmosphere.x - 1.0 : 0.35;
    density = dailyDensity(density, 0.045, 0x36f779adu);
    float haze = mix(0.24, 1.0, smoothstep(0.35, 0.55, density));
    float extinction = 0.90 * pow(density, 4.0) * haze + density * mix(0.007, 0.060, rainStrength);
#ifdef VEILED_HOST_BUILD
    return extinction;
#else
    return extinction * (float(DISTANCE_FOG_STRENGTH) / 100.0);
#endif
}

const float fogHeightScale = 112.0;
const float minimumFogDensity = 0.22;

float fogDensityAtHeight(float height) {
    return mix(minimumFogDensity, 1.0, exp(-max(height - 72.0, 0.0) / fogHeightScale));
}

float integratedFogHeight(float height) {
    float above = max(height - 72.0, 0.0);
    return min(height - 72.0, 0.0) + minimumFogDensity * above
        + (1.0 - minimumFogDensity) * fogHeightScale * (1.0 - exp(-above / fogHeightScale));
}

float fogPathLength(float distance, float height, float directionY) {
    float endHeight = height + directionY * distance;
    if (abs(endHeight - height) < 0.1) {
        return distance * fogDensityAtHeight(0.5 * (height + endHeight));
    }

    return (integratedFogHeight(endHeight) - integratedFogHeight(height)) / directionY;
}

#endif
