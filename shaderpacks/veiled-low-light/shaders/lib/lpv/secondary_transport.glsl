#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/material.glsl"
#include "/lib/lpv/secondary_domain.glsl"

uniform sampler3D veiledSecondarySeedTex;
uniform sampler3D SECONDARY_INPUT;

vec3 readSecondaryInput(ivec3 cell) {
    return texelFetch(SECONDARY_INPUT, cell, 0).rgb;
}

bool secondaryTransportReceiver(ivec3 cell, out uint receiver) {
    if (!secondaryCellInSolveDomain(cell) || !opticalCellKnown(cell)) return false;
    receiver = opticalMaterial(cell);
    return materialFaces(receiver) != 63u;
}

bool secondaryTransportDonor(ivec3 donor, uint receiver, int face) {
    return materialFaceOpen(receiver, face) && secondaryCellInSolveDomain(donor) && opticalCellKnown(donor)
        && materialFaceOpen(opticalMaterial(donor), face ^ 1);
}

vec3 secondaryTransportCoefficient(uint receiver) {
    precise vec3 coefficient = materialTransmission(receiver) * (secondaryRetention / 6.0);
    return coefficient;
}

vec3 secondaryUpdate(vec3 gathered, vec3 coefficient, vec3 seed) {
    precise vec3 next = seed + coefficient * gathered;
    return next;
}

vec3 iterateSecondary(ivec3 cell) {
    uint receiver;
    if (!secondaryTransportReceiver(cell, receiver)) return vec3(0.0);

    precise vec3 gathered = vec3(0.0);
    for (int face = 0; face < 6; ++face) {
        ivec3 donor = cell + lpvNeighbors[face];
        if (secondaryTransportDonor(donor, receiver, face)) gathered += readSecondaryInput(donor);
    }
    return secondaryUpdate(gathered, secondaryTransportCoefficient(receiver),
        texelFetch(veiledSecondarySeedTex, cell, 0).rgb);
}
