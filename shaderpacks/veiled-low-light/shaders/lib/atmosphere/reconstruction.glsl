#include "/lib/atmosphere/sampling.glsl"

#define ATMOSPHERE_DEPTH_TOLERANCE 0.015

bool finiteAtmosphereValue(vec4 value) {
    return !any(isnan(value)) && !any(isinf(value));
}

bool reconstructAtmosphere(
    sampler2D contributionBuffer,
    sampler2D guideBuffer,
    ivec2 fullPixel,
    vec2 expectedGuide,
    out vec4 contribution,
    out float auxiliary
) {
    ivec2 fullExtent = textureSize(ATMOSPHERE_DEPTH, 0);
    ivec2 lowExtent = textureSize(contributionBuffer, 0);
    contribution = vec4(0.0);
    auxiliary = 0.0;

    if (any(isnan(expectedGuide)) || any(isinf(expectedGuide))
            || any(lessThan(fullPixel, ivec2(0)))
            || any(greaterThanEqual(fullPixel, fullExtent))
            || !atmosphereSamplingFits(fullExtent, lowExtent)
            || any(notEqual(textureSize(guideBuffer, 0), lowExtent))) return false;

    AtmosphereAxis ax = atmosphereAxis(fullPixel.x, fullExtent.x, lowExtent.x);
    AtmosphereAxis ay = atmosphereAxis(fullPixel.y, fullExtent.y, lowExtent.y);
    float totalWeight = 0.0;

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
            if (!finiteAtmosphereValue(guide) || guide.w < 0.5
                    || abs(guide.y - expectedGuide.y) > 0.5) return false;

            if (expectedGuide.y < 0.5
                    && abs(guide.x - expectedGuide.x)
                        > ATMOSPHERE_DEPTH_TOLERANCE) return false;

            vec4 tap = texelFetch(contributionBuffer, samplePixel, 0);
            if (!finiteAtmosphereValue(tap)) return false;
            contribution += weight * tap;
            auxiliary += weight * guide.z;
            totalWeight += weight;
        }
    }

    if (totalWeight <= 0.0) return false;
    contribution /= totalWeight;
    auxiliary /= totalWeight;
    return true;
}
