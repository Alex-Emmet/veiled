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

vec4 readTintLight(ivec3 cell, bool current) {
    return lpvWriteA() == current ? imageLoad(veiledLightA, cell) : imageLoad(veiledLightB, cell);
}

void writeTintLight(ivec3 cell, bool current, vec4 tint) {
    if (lpvWriteA() == current) imageStore(veiledLightA, cell, tint);
    else imageStore(veiledLightB, cell, tint);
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

void reprojectTintCell(ivec3 cell) {
    uvec4 previousOrigin = previousLpvState(1);
    ivec3 originDelta = cameraPositionInt - ivec3(previousOrigin.xyz);
    ivec3 oldCell = cell + originDelta;
    uint material = currentMaterial(cell);
    bool historyValid = lpvMatches(previousLpvState(0), previousOrigin, frameCounter - 1)
        && lpvInside(oldCell) && previousMaterial(oldCell) == material;
    vec4 projected = historyValid && materialFaces(material) != 63u
        ? readTintLight(oldCell, false) : vec4(materialEmission(material), 0.0);
    if (projected.a > 0.0) {
        for (int face = 0; face < 6; ++face) {
            ivec3 neighbour = cell + lpvNeighbors[face];
            ivec3 previousNeighbour = oldCell + lpvNeighbors[face];
            bool inside = lpvInside(neighbour);
            if (inside != lpvInside(previousNeighbour)
                    || (inside && currentMaterial(neighbour) != previousMaterial(previousNeighbour))) {
                projected.a = 0.0;
                break;
            }
        }
    }
    writeTintLight(cell, true, projected);
}

void iterateTintCell(ivec3 cell, bool publish, float seconds) {
    uint receiver = currentMaterial(cell);
    vec3 gathered = vec3(0.0);
    for (int face = 0; face < 6; ++face) {
        ivec3 donor = cell + lpvNeighbors[face];
        if (!lpvInside(donor) || !materialFaceOpen(receiver, face)) continue;

        uint material = currentMaterial(donor);
        gathered += materialFaceOpen(material, face ^ 1)
            ? readTintLight(donor, !publish).rgb : materialEmission(material);
    }

    vec3 source = materialEmission(receiver);
    vec3 result = source + materialTransmission(receiver) * (0.85 / 6.0) * gathered;
    vec4 inputTint = readTintLight(cell, !publish);
    float age = inputTint.a;
    if (any(isnan(result)) || any(isinf(result))) {
        result = source;
        age = 0.0;
    } else if (publish) {
        vec3 change = abs(result - inputTint.rgb);
        // Compare with one relative RGBA16F mantissa step and a floor for negligible tint.
        vec3 resolution = max(vec3(1e-5), max(result, inputTint.rgb) / 1024.0);
        age = all(lessThanEqual(change, resolution)) ? min(age + max(seconds, 0.0), lpvTintFadeSeconds) : 0.0;
    }

    writeTintLight(cell, publish, vec4(result, age));
}
