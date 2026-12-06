#ifndef VEILED_LPV_DIRECT_DOMAIN_GLSL
#define VEILED_LPV_DIRECT_DOMAIN_GLSL

#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/catalogue.glsl"
#include "/lib/lpv/cutout_data.glsl"
#include "/lib/shadow/coverage.glsl"

uniform bool veiledCasterIndependentTerrain;

const float directMaxEmitterRange = opticalMaxEmitterRange;
const float directCaptureHalo = float(VEILED_LPV_DIRECT_SUPPORT_HALO);

float directCoverageMargin(vec3 receiver) {
    vec3 position = lpvPosition(receiver);
    vec3 edge = min(position, vec3(lpvSize) - position);
    float cellMargin = min(min(edge.x, edge.y), edge.z);
    if (!veiledCasterIndependentTerrain || readDirectStatus(directCutoutDependency) != 0u) {
        float terrainMargin = shadowCasterDistance() - max(abs(receiver.x), abs(receiver.z));
        cellMargin = min(cellMargin, terrainMargin);
    }
    return cellMargin - directCaptureHalo;
}

#endif
