#include "/lib/lpv/current_material.glsl"
#include "/lib/lpv/secondary_domain.glsl"

const float secondaryRetention = 0.85;

uniform sampler3D veiledSecondarySeedTex;
uniform sampler3D SECONDARY_INPUT;

vec3 readSecondaryInput(ivec3 cell) {
    return texelFetch(SECONDARY_INPUT, cell, 0).rgb;
}

vec3 iterateSecondary(ivec3 cell) {
    uint receiver = sampledMaterial(cell);
    if (!secondaryCellInSolveDomain(cell) || materialFaces(receiver) == 63u) return vec3(0.0);

    vec3 gathered = vec3(0.0);
    for (int face = 0; face < 6; ++face) {
        ivec3 donor = cell + lpvNeighbors[face];
        if (!secondaryCellInSolveDomain(donor) || !materialFaceOpen(receiver, face)) continue;
        if (!materialFaceOpen(sampledMaterial(donor), face ^ 1)) continue;
        gathered += readSecondaryInput(donor);
    }
    return texelFetch(veiledSecondarySeedTex, cell, 0).rgb
        + materialTransmission(receiver) * (secondaryRetention / 6.0) * gathered;
}
