#ifdef VEILED_FOG_VOLUME_ACTIVE
#include "/lib/atmosphere/fog_integrate.glsl"
#include "/lib/atmosphere/fog_volume_layout.glsl"

layout(local_size_x = 8, local_size_y = 8) in;
layout(rgba16f) uniform writeonly image2D colorimg14;
layout(rgba32f) uniform writeonly image2D colorimg15;

FogResult evaluateFogSegment(FogRay ray, float extinction, float distance, float travelLimit, float opticalDepth,
        out bool ambientKnown) {
    vec2 levels;
    ambientKnown = fogSpatialLevels(ray, distance, levels);
    vec3 contribution = fogAmbient(ray, levels);
    vec3 shafts = vec3(0.0);
    if (ray.hasDirectLight) {
#if defined(VEILED_FOG_SHADOWS) || defined(VEILED_CLOUD_SHADOWS)
        if (distance <= travelLimit) shafts = fogDirectAt(ray, distance);
#else
        shafts = ray.directional;
#endif
    }
    if (ray.hasLocalLight && distance <= travelLimit) contribution += fogLocalAt(ray, distance);

    float absorption = absorbedFraction(opticalDepth);
    return FogResult((contribution + shafts) * absorption, exp(-opticalDepth),
        luminance(shafts) * absorption * (ray.lunar ? -1.0 : 1.0));
}

void storeFogPrefix(ivec2 column, int slice, FogResult fog, float opticalDepth, bool ambientKnown) {
    ivec2 pixel = fogPrefixPixel(column, slice);
    imageStore(colorimg14, pixel, vec4(fog.radiance, fog.transmittance));
    imageStore(colorimg15, pixel, vec4(opticalDepth, fog.signedShaft, float(ambientKnown), 1.0));
}

void main() {
    ivec2 column = ivec2(gl_GlobalInvocationID.xy);
    if (any(greaterThanEqual(column, fogVolumeColumns))) return;
    if (any(notEqual(imageSize(colorimg14), fogVolumeExtent))
            || any(notEqual(imageSize(colorimg15), fogVolumeExtent))) return;

    ivec2 fullExtent = textureSize(depthtex1, 0);
    bool ready = fogVolumeAvailable() && atmosphereSamplingFits(fullExtent, fogVolumeColumns);
    float logLimit = fogVolumeLogLimit();
    if (all(equal(column, ivec2(0)))) {
        imageStore(colorimg15, fogVolumeDescriptor(0), fogVolumeFrameStamp());
        imageStore(colorimg15, fogVolumeDescriptor(1), vec4(vec2(fullExtent), logLimit, float(ready)));
        imageStore(colorimg15, fogVolumeDescriptor(2), vec4(taaCurrentJitterUv(), float(isEyeInWater), 0.0));
        for (int i = 0; i < 4; ++i) imageStore(colorimg15, fogVolumeDescriptor(3 + i), gbufferProjectionInverse[i]);
    }
    if (!ready) return;

    ivec2 pixel = atmosphereSourcePixel(column, fullExtent, fogVolumeColumns);
    AtmosphereEndpoint endpoint = atmosphereEndpoint(depthtex1, pixel);
    vec2 guide = endpoint.guide;
    // The full ray reaches beyond the column's opaque pixel for transparent receivers.
    endpoint.directionView = normalize(viewPointAtDepth(endpoint.fullUv, 0.5));
    float extinction = fogExtinction();
    FogRay ray = describeFogRay(endpoint, extinction);
    float maximumDistance = fogSliceDistance(fogVolumeSlices - 1, logLimit);
    float travelLimit = extinction > 0.0 ? fogTravelLimit(ray, extinction, maximumDistance) : 0.0;
    FogResult fog = clearFog();
    bool ambientKnown = true;
    imageStore(colorimg14, fogPrefixPixel(column, 0), vec4(0.0, 0.0, 0.0, 1.0));
    imageStore(colorimg15, fogPrefixPixel(column, 0), vec4(guide, float(endpoint.hand), 1.0));

    float previousDistance = 0.0;
    float previousTau = 0.0;
#ifdef VEILED_TAA_ACTIVE
    // Temporal resolve averages a moving sample point over each slice instead of a fixed midpoint.
    float jitter = fract(52.9829189 * fract(dot(vec2(column) + float(frameCounter % 64) * vec2(5.588238, 3.143298),
        vec2(0.06711056, 0.00583715))));
#else
    const float jitter = 0.5;
#endif
    for (int slice = 1; slice < fogVolumeSlices; ++slice) {
        float distance = fogSliceDistance(slice, logLimit);
        float opticalDepth = max(previousTau, fogOpticalDepth(ray, extinction, distance));
        if (extinction > 0.0) {
            bool segmentKnown;
            FogResult segment = evaluateFogSegment(ray, extinction, mix(previousDistance, distance, jitter),
                travelLimit, opticalDepth - previousTau, segmentKnown);
            fog = composeFog(fog, segment);
            ambientKnown = ambientKnown && segmentKnown;
        }
        storeFogPrefix(column, slice, fog, opticalDepth, ambientKnown);
        previousDistance = distance;
        previousTau = opticalDepth;
    }
}
#else
layout(local_size_x = 1) in;
void main() {}
#endif
