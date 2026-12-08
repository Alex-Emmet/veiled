#ifndef VEILED_CLOUD_SHADOW_GLSL
#define VEILED_CLOUD_SHADOW_GLSL

#include "/lib/pipeline/features.glsl"
#include "/lib/skylight.glsl"
#include "/lib/atmosphere.glsl"
#include "/lib/clouds.glsl"
#include "/lib/pipeline/coordinates.glsl"

uniform sampler2D colortex8;

// point: camera-anchor-relative X/Z, absolute Y.
// directionWorld: normalized direction represented by colortex8.
float activeCloudTransmission(
    CloudLayer layer,
    vec3 point,
    vec3 directionWorld
) {
#ifndef VEILED_CLOUD_SHADOWS
    return 1.0;
#else
    if (layer.density <= 0.0 || directionWorld.y <= 0.0) return 1.0;
    if (point.y >= layer.base + layer.thickness) return 1.0;

    // A base-plane cache cannot describe the remaining path from inside.
    if (point.y > layer.base) {
        point.xz += layer.offset;
        float transmission = cloudLightTransmission(
            layer, point, directionWorld, cloudTraceLimit
        );
        return mix(1.0, transmission, cloudPresentationMultiplier());
    }

    float travelToBase =
        (layer.base - point.y) / directionWorld.y;
    if (travelToBase >= cloudTraceLimit) return 1.0;

    vec2 patternPosition = point.xz + layer.offset
        + directionWorld.xz * travelToBase;
    float transmission = sampleCloudField(colortex8, patternPosition, layer.period);

    float weight = cloudPresentationMultiplier() * (
        1.0 - smoothstep(800.0, cloudTraceLimit, travelToBase)
    );
    return mix(1.0, transmission, weight);
#endif
}

float cloudTransmissionForPlayer(
    vec3 positionPlayer,
    vec3 activeLightWorld
) {
#ifndef VEILED_CLOUD_SHADOWS
    return 1.0;
#else
    float transmission = activeCloudTransmission(
        cloudLayer(),
        cloudFramePointFromPlayer(positionPlayer),
        activeLightWorld
    );

    // Preserve the source's surface attenuation strength.
    return mix(1.0, transmission, 0.85);
#endif
}

float cloudTransmissionForSurface(
    vec3 positionView,
    vec3 activeLightView
) {
    return cloudTransmissionForPlayer(playerPointFromView(positionView), worldDirectionFromView(activeLightView));
}

#endif
