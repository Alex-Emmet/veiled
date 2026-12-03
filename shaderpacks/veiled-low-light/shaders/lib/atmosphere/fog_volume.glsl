#ifndef VEILED_FOG_VOLUME_GLSL
#define VEILED_FOG_VOLUME_GLSL

#include "/lib/atmosphere/fog_volume_layout.glsl"
#include "/lib/atmosphere/transfer.glsl"

uniform sampler2D colortex14;
uniform sampler2D colortex15;

bool fogVolumeMatches(ivec2 fullExtent, float logLimit) {
    if (!fogVolumeAvailable() || !atmosphereSamplingFits(fullExtent, fogVolumeColumns)
            || any(notEqual(textureSize(colortex14, 0), fogVolumeExtent))
            || any(notEqual(textureSize(colortex15, 0), fogVolumeExtent))
            || any(notEqual(texelFetch(colortex15, fogVolumeDescriptor(0), 0), fogVolumeFrameStamp()))
            || any(notEqual(texelFetch(colortex15, fogVolumeDescriptor(1), 0), vec4(vec2(fullExtent), logLimit, 1.0)))
            || any(notEqual(texelFetch(colortex15, fogVolumeDescriptor(2), 0), vec4(taaCurrentJitterUv(), 0.0, 0.0)))) return false;
    for (int i = 0; i < 4; ++i) {
        if (any(notEqual(texelFetch(colortex15, fogVolumeDescriptor(3 + i), 0), gbufferProjectionInverse[i]))) return false;
    }
    return true;
}

bool fogPrefixFinite(vec4 value) {
    return !any(isnan(value)) && !any(isinf(value));
}

bool readFogColumn(ivec2 column, int slice, float fraction, vec2 expectedGuide,
        out FogResult fog, out bool ambientKnown, out uint reason) {
    vec4 guide = texelFetch(colortex15, fogPrefixPixel(column, 0), 0);
    reason = atmosphereSupportRejected;
    if (!fogPrefixFinite(guide) || guide.w != 1.0) return false;
    if (guide.z != 0.0 || guide.y != expectedGuide.y
            || (guide.y < 0.5 && abs(guide.x - expectedGuide.x) > 0.015)) {
        reason = atmosphereDepthRejected;
        return false;
    }

    ivec2 a = fogPrefixPixel(column, slice);
    ivec2 b = fogPrefixPixel(column, slice + 1);
    vec4 start = texelFetch(colortex14, a, 0);
    vec4 end = texelFetch(colortex14, b, 0);
    vec4 startInfo = slice == 0 ? vec4(0.0, 0.0, 1.0, 1.0) : texelFetch(colortex15, a, 0);
    vec4 endInfo = texelFetch(colortex15, b, 0);
    if (!fogPrefixFinite(start) || !fogPrefixFinite(end) || !fogPrefixFinite(startInfo) || !fogPrefixFinite(endInfo)
            || startInfo.w != 1.0 || endInfo.w != 1.0 || endInfo.x < startInfo.x
            || startInfo.x < 0.0 || start.a < 0.0 || start.a > 1.0 || end.a < 0.0 || end.a > 1.0) return false;

    float opticalDepth = endInfo.x - startInfo.x;
    float absorption = absorbedFraction(opticalDepth);
    float stepWeight = absorption > 0.0 ? absorbedFraction(fraction * opticalDepth) / absorption : fraction;
    fog = FogResult(mix(start.rgb, end.rgb, stepWeight), exp(-mix(startInfo.x, endInfo.x, fraction)),
        mix(startInfo.y, endInfo.y, stepWeight));
    ambientKnown = (fraction == 0.0 ? startInfo.z : endInfo.z) == 1.0;
    return true;
}

bool sampleFogVolume(AtmosphereEndpoint endpoint, float cloudDistance, out JointFog fog, out bool ambientKnown,
        out uint reason) {
    fog = JointFog(clearFog(), clearFog());
    ambientKnown = false;
    ivec2 fullExtent = textureSize(depthtex1, 0);
    float logLimit = fogVolumeLogLimit();
    reason = atmosphereDescriptorRejected;
    if (any(lessThan(endpoint.pixel, ivec2(0))) || any(greaterThanEqual(endpoint.pixel, fullExtent))
            || !fogVolumeMatches(fullExtent, logLimit)) return false;

    vec2 distance = vec2(endpoint.distanceAlongRay, cloudDistance);
    if (any(isnan(distance)) || any(isinf(distance)) || any(lessThan(distance, vec2(0.0)))
            || any(greaterThan(distance, vec2(fogSliceDistance(fogVolumeSlices - 1, logLimit))))) return false;
    AtmosphereEndpoint opaque = atmosphereEndpoint(depthtex1, endpoint.pixel);
    if (opaque.hand || isnan(opaque.distanceAlongRay) || isinf(opaque.distanceAlongRay)
            || endpoint.distanceAlongRay > opaque.distanceAlongRay || cloudDistance > endpoint.distanceAlongRay) {
        reason = atmosphereDepthRejected;
        return false;
    }
    ivec2 slice = min(ivec2(log2(1.0 + distance) / logLimit * float(fogVolumeSlices - 1)), ivec2(fogVolumeSlices - 2));
    vec2 nearDistance = vec2(fogSliceDistance(slice.x, logLimit), fogSliceDistance(slice.y, logLimit));
    vec2 farDistance = vec2(fogSliceDistance(slice.x + 1, logLimit), fogSliceDistance(slice.y + 1, logLimit));
    vec2 fraction = clamp((distance - nearDistance) / (farDistance - nearDistance), 0.0, 1.0);

    vec2 guide = opaque.guide;
    AtmosphereAxis ax = atmosphereAxis(endpoint.pixel.x, fullExtent.x, fogVolumeColumns.x);
    AtmosphereAxis ay = atmosphereAxis(endpoint.pixel.y, fullExtent.y, fogVolumeColumns.y);
    fog.toEnd = FogResult(vec3(0.0), 0.0, 0.0);
    fog.toCloud = cloudDistance > 0.0 ? fog.toEnd : clearFog();
    bool first = true;
    bool cloudAmbientKnown = false;
    for (int y = 0; y < 2; ++y) {
        for (int x = 0; x < 2; ++x) {
            float weight = (x == 0 ? 1.0 - ax.fraction : ax.fraction)
                * (y == 0 ? 1.0 - ay.fraction : ay.fraction);
            if (weight <= 0.0) continue;
            ivec2 column = ivec2(x == 0 ? ax.lower : ax.upper, y == 0 ? ay.lower : ay.upper);
            FogResult end;
            bool endKnown;
            if (!readFogColumn(column, slice.x, fraction.x, guide, end, endKnown, reason)) return false;
            if (!first && ambientKnown != endKnown) {
                reason = atmosphereMediumUnavailable;
                return false;
            }
            ambientKnown = endKnown;
            fog.toEnd.radiance += end.radiance * weight;
            fog.toEnd.transmittance += end.transmittance * weight;
            fog.toEnd.signedShaft += end.signedShaft * weight;
            if (cloudDistance > 0.0) {
                FogResult cloud;
                bool cloudKnown;
                if (!readFogColumn(column, slice.y, fraction.y, guide, cloud, cloudKnown, reason)) return false;
                if (!first && cloudAmbientKnown != cloudKnown) {
                    reason = atmosphereMediumUnavailable;
                    return false;
                }
                cloudAmbientKnown = cloudKnown;
                fog.toCloud.radiance += cloud.radiance * weight;
                fog.toCloud.transmittance += cloud.transmittance * weight;
                fog.toCloud.signedShaft += cloud.signedShaft * weight;
            }
            first = false;
        }
    }
    reason = first ? atmosphereSupportRejected : ambientKnown ? atmosphereAccepted : atmosphereMediumUnavailable;
    return !first;
}

#endif
