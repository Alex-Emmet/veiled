#define LPV_COMPUTE
#include "/lib/lpv/resources.glsl"
#include "/lib/lpv/coordinates.glsl"
#include "/lib/lpv/material.glsl"

layout(r32ui) uniform uimage3D veiledMaterialA;
layout(r32ui) uniform uimage3D veiledMaterialB;
layout(rgba16f) uniform image3D veiledLightA;
layout(rgba16f) uniform image3D veiledLightB;
layout(rgba32ui) uniform uimage2D veiledLpvStateA;
layout(rgba32ui) uniform uimage2D veiledLpvStateB;

uint currentMaterial(ivec3 cell) {
    return lpvWriteA() ? imageLoad(veiledMaterialA, cell).r : imageLoad(veiledMaterialB, cell).r;
}

uint previousMaterial(ivec3 cell) {
    return lpvWriteA() ? imageLoad(veiledMaterialB, cell).r : imageLoad(veiledMaterialA, cell).r;
}

vec4 previousLight(ivec3 cell) {
    return lpvWriteA() ? imageLoad(veiledLightB, cell) : imageLoad(veiledLightA, cell);
}

uvec4 previousLpvState(int texel) {
    ivec2 pixel = ivec2(texel, 0);
    return lpvWriteA() ? imageLoad(veiledLpvStateB, pixel) : imageLoad(veiledLpvStateA, pixel);
}

void publishLpvState(int texel, uvec4 value) {
    ivec2 pixel = ivec2(texel, 0);
    if (lpvWriteA()) imageStore(veiledLpvStateA, pixel, value);
    else imageStore(veiledLpvStateB, pixel, value);
}

vec3 donorRadiance(ivec3 donor, uint material, ivec3 originDelta, bool historyValid) {
    vec3 source = materialEmission(material);
    if (materialFaces(material) == 63u) return source;

    ivec3 oldCell = donor + originDelta;
    if (!historyValid || !lpvInside(oldCell) || previousMaterial(oldCell) != material) return source;
    return previousLight(oldCell).rgb;
}

void propagateCell(ivec3 cell) {
    uvec4 previousOrigin = previousLpvState(1);
    bool historyValid = lpvMatches(previousLpvState(0), previousOrigin, frameCounter - 1);
    ivec3 originDelta = cameraPositionInt - ivec3(previousOrigin.xyz);
    historyValid = historyValid && all(lessThan(abs(originDelta), lpvSize));

    uint receiver = currentMaterial(cell);
    vec3 gathered = vec3(0.0);
    for (int face = 0; face < 6; ++face) {
        ivec3 donor = cell + lpvNeighbors[face];
        if (!lpvInside(donor) || !materialFaceOpen(receiver, face)) continue;

        uint material = currentMaterial(donor);
        if (materialFaceOpen(material, face ^ 1)) {
            gathered += donorRadiance(donor, material, originDelta, historyValid);
        } else {
            gathered += materialEmission(material);
        }
    }

    vec3 source = materialEmission(receiver);

    vec3 result = source + materialTransmission(receiver) * (0.85 / 6.0) * gathered;
    if (any(isnan(result)) || any(isinf(result))) result = source;

    ivec3 oldCell = cell + originDelta;
    float age = 0.0;
    if (historyValid && lpvInside(oldCell) && previousMaterial(oldCell) == receiver) {
        age = min(previousLight(oldCell).a + 1.0, 16.0);
    }

    if (lpvWriteA()) imageStore(veiledLightA, cell, vec4(result, age));
    else imageStore(veiledLightB, cell, vec4(result, age));
}
