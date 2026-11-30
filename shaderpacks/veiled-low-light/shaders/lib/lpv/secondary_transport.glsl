#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/material.glsl"
#include "/lib/lpv/secondary_domain.glsl"

uniform sampler3D veiledSecondarySeedTex;
uniform sampler3D SECONDARY_INPUT;

vec3 readSecondaryInput(ivec3 cell) {
    return texelFetch(SECONDARY_INPUT, cell, 0).rgb;
}

vec3 iterateSecondary(ivec3 cell) {
    if (!secondaryCellInSolveDomain(cell) || !opticalCellKnown(cell)) return vec3(0.0);
    uint receiver = opticalMaterial(cell);
    if (materialFaces(receiver) == 63u) return vec3(0.0);

    vec3 gathered = vec3(0.0);
    for (int face = 0; face < 6; ++face) {
        ivec3 donor = cell + lpvNeighbors[face];
        if (!secondaryCellInSolveDomain(donor) || !opticalCellKnown(donor) || !materialFaceOpen(receiver, face)) continue;
        if (!materialFaceOpen(opticalMaterial(donor), face ^ 1)) continue;
        gathered += readSecondaryInput(donor);
    }
    return texelFetch(veiledSecondarySeedTex, cell, 0).rgb
        + materialTransmission(receiver) * (secondaryRetention / 6.0) * gathered;
}
