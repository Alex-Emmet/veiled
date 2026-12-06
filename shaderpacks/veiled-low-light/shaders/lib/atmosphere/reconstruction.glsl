#include "/lib/atmosphere/sampling.glsl"

const float atmosphereDepthTolerance = 0.015;
const float minimumAtmosphereSupport = 0.55;
const float minimumAtmosphereConfidence = 0.70;

bool finiteAtmosphereValue(vec4 value) {
    return !any(isnan(value)) && !any(isinf(value));
}

bool reconstructAtmosphere(
    sampler2D contributionBuffer,
    sampler2D guideBuffer,
    AtmosphereEndpoint endpoint,
    out vec4 contribution,
    out float auxiliary,
    out float support,
    out uint reason
) {
    contribution = vec4(0.0);
    auxiliary = 0.0;
    support = 0.0;
    reason = atmosphereDescriptorRejected;
#ifdef VEILED_ATMOSPHERE_REFERENCE
    return false;
#else
    ivec2 fullExtent = textureSize(ATMOSPHERE_DEPTH, 0);
    ivec2 lowExtent = textureSize(contributionBuffer, 0);
    ivec2 fullPixel = endpoint.pixel;
    vec2 expectedGuide = endpoint.guide;

    if (any(isnan(expectedGuide)) || any(isinf(expectedGuide))
            || any(lessThan(fullPixel, ivec2(0)))
            || any(greaterThanEqual(fullPixel, fullExtent))
            || !atmosphereSamplingFits(fullExtent, lowExtent)
            || any(notEqual(textureSize(guideBuffer, 0), lowExtent))) return false;

#ifdef VEILED_GATHER_LAYERED_CLOUD
    if (any(notEqual(textureSize(colortex13, 0), lowExtent))) return false;
    vec2 cloudDepthRange = vec2(1e30, 0.0);
    bool clearTap = false;
#endif

    AtmosphereAxis ax = atmosphereAxis(fullPixel.x, fullExtent.x, lowExtent.x);
    AtmosphereAxis ay = atmosphereAxis(fullPixel.y, fullExtent.y, lowExtent.y);
    float totalWeight = 0.0;
    bool depthRejected = false;

    for (int y = 0; y < 2; ++y) {
        for (int x = 0; x < 2; ++x) {
            float wx = x == 0 ? 1.0 - ax.fraction : ax.fraction;
            float wy = y == 0 ? 1.0 - ay.fraction : ay.fraction;
            float weight = wx * wy;
            if (weight <= 0.0) continue;

            ivec2 samplePixel = ivec2(
                x == 0 ? ax.lower : ax.upper,
                y == 0 ? ay.lower : ay.upper
            );
            vec4 guide = texelFetch(guideBuffer, samplePixel, 0);
            if (!finiteAtmosphereValue(guide) || guide.w < 0.5) continue;

            float depthError = expectedGuide.y < 0.5 ? abs(guide.x - expectedGuide.x) : 0.0;
            if (abs(guide.y - expectedGuide.y) > 0.5 || depthError > atmosphereDepthTolerance) {
                depthRejected = true;
                continue;
            }

            vec4 tap = texelFetch(contributionBuffer, samplePixel, 0);
            if (!finiteAtmosphereValue(tap)) continue;

#ifdef VEILED_GATHER_LAYERED_CLOUD
            vec4 cloudGuide = texelFetch(colortex13, samplePixel, 0);
            if (!finiteAtmosphereValue(cloudGuide) || cloudGuide.w < 0.5
                    || any(notEqual(cloudGuide.xy, guide.xy))
                    || tap.a < 0.0 || tap.a > 1.0) continue;

            if (tap.a > 0.0) {
                if (cloudGuide.z < 0.0 || cloudGuide.z > endpoint.distanceAlongRay) continue;
                float logCloudDepth = log2(1.0 + cloudGuide.z);
                cloudDepthRange.x = min(cloudDepthRange.x, logCloudDepth);
                cloudDepthRange.y = max(cloudDepthRange.y, logCloudDepth);
            } else {
                clearTap = true;
            }
#endif

            support += weight;
            weight *= 1.0 - 0.5 * (depthError / atmosphereDepthTolerance);
            contribution += weight * tap;
            auxiliary += weight * guide.z;
            totalWeight += weight;
        }
    }

    reason = depthRejected ? atmosphereDepthRejected : atmosphereSupportRejected;
    if (support < minimumAtmosphereSupport || totalWeight < minimumAtmosphereConfidence * support) return false;
#ifdef VEILED_GATHER_LAYERED_CLOUD
    bool cloudyTap = cloudDepthRange.y >= cloudDepthRange.x;
    if (cloudyTap && (clearTap || cloudDepthRange.y - cloudDepthRange.x > 0.16)) {
        reason = atmosphereDepthRejected;
        return false;
    }
#endif
    reason = atmosphereAccepted;
    contribution /= totalWeight;
    auxiliary /= totalWeight;
    return true;
#endif
}
