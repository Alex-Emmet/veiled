#ifndef VEILED_LPV_SECONDARY_SAMPLE_GLSL
#define VEILED_LPV_SECONDARY_SAMPLE_GLSL

#include "/lib/lpv/secondary_domain.glsl"

uniform sampler3D veiledSecondaryATex;

struct SecondarySample {
    vec3 radiance;
    bool complete;
};

SecondarySample sampleSecondaryRadiance(vec3 receiver) {
    SecondarySample incomplete = SecondarySample(vec3(0.0), false);
    vec3 query = lpvPosition(receiver);
    vec3 position = query - 0.5;
    ivec3 first = ivec3(floor(position));
    ivec3 containing = ivec3(floor(query)) - first;
    int origin = containing.x + 2 * containing.y + 4 * containing.z;

    uint words[8];
    for (int i = 0; i < 8; ++i) {
        ivec3 cell = first + lpvCornerOffset(i);
        if (!secondaryCellInSolveDomain(cell) || !opticalCellKnown(cell)) return incomplete;
        words[i] = sampledMaterial(cell);
    }
    if (materialFaces(words[origin]) == 63u) return incomplete;

    vec3 fraction = fract(position);
    float visibility[8];
    lpvCornerVisibility(words, origin, fraction, false, visibility);
    vec3 sum = vec3(0.0);
    float weights = 0.0;
    for (int i = 0; i < 8; ++i) {
        ivec3 corner = lpvCornerOffset(i);
        vec3 trilinear = mix(1.0 - fraction, fraction, vec3(corner));
        float weight = trilinear.x * trilinear.y * trilinear.z * visibility[i];
        if (weight <= 0.0) continue;

        sum += texelFetch(veiledSecondaryATex, first + corner, 0).rgb * weight;
        weights += weight;
    }
    if (weights <= 0.0 || any(isnan(sum)) || any(isinf(sum))) return incomplete;
    return SecondarySample(sum / weights, true);
}

#endif
