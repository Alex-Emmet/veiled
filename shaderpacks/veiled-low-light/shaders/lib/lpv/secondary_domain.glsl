#ifndef VEILED_LPV_SECONDARY_DOMAIN_GLSL
#define VEILED_LPV_SECONDARY_DOMAIN_GLSL

#include "/lib/lpv/coordinates.glsl"
#include "/lib/lpv/cutout_data.glsl"
#include "/lib/shadow/coverage.glsl"

const float directRadius = 6.0;
const float directGuard = ceil(directRadius + cutoutOverhang + lightReceiverOffset);
const float secondaryRetention = 0.85;

float directCoverageMargin(vec3 receiver) {
    vec3 position = lpvPosition(receiver);
    vec3 edge = min(position, vec3(lpvSize) - position);
    float cellMargin = min(min(edge.x, edge.y), edge.z);
    float terrainMargin = shadowCasterDistance() - max(abs(receiver.x), abs(receiver.z));
    return min(cellMargin, terrainMargin) - directGuard;
}

bool secondaryCellInSolveDomain(ivec3 cell) {
    // The seed point can lie on any face of this cell.
    return directCoverageMargin(playerFromLpv(vec3(cell) + 0.5)) >= 0.5;
}

#endif
