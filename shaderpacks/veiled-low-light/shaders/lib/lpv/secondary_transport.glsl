#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/material.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/interval.glsl"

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

bool secondaryTransportRowBoundValid(vec3 coefficient) {
    if (!validSecondaryNumber(coefficient)) return false;
    precise vec3 rowMaximum = coefficient * 6.0;
    return all(lessThanEqual(upperSecondaryBound(rowMaximum), vec3(secondaryContractionUpper)));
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

bool currentSecondaryImage(ivec3 cell, float bound, bool verifyRow, out RadianceInterval sum) {
    sum = RadianceInterval(vec3(0.0), vec3(0.0));
    if (!secondaryCellInSolveDomain(cell)) return true;

    bool knownReceiver = opticalCellKnown(cell);
    uint receiver = knownReceiver ? opticalMaterial(cell) : 0u;
    if (!knownReceiver || materialTransportKind(receiver) != OPTICAL_TRANSPORT_EXACT) {
        sum.upper = vec3(bound);
        return true;
    }
    if (materialFaces(receiver) == 63u) return true;

    vec4 seed = texelFetch(veiledSecondarySeedTex, cell, 0);
    if (!validStoredSecondaryInterval(seed)) return false;
    vec3 coefficient = secondaryTransportCoefficient(receiver);
    if (verifyRow && !secondaryTransportRowBoundValid(coefficient)) return false;
    if (bound == 0.0) return all(equal(seed, vec4(0.0)));

    sum = unpackSecondaryInterval(seed);
    if (verifyRow) {
        // Test the supersolution with the unbounded seed before any field clamp.
        precise float transportBound = secondaryContractionUpper * bound;
        precise vec3 rowBound = sum.upper + upperSecondaryBound(vec3(transportBound));
        if (!all(lessThanEqual(upperSecondaryBound(rowBound), vec3(bound)))) return false;
    }

    for (int face = 0; face < 6; ++face) {
        ivec3 donor = cell + lpvNeighbors[face];
        if (!materialFaceOpen(receiver, face) || !secondaryCellInSolveDomain(donor)) continue;
        bool known = opticalCellKnown(donor);
        uint donorMaterial = known ? opticalMaterial(donor) : 0u;
        known = known && materialTransportKind(donorMaterial) == OPTICAL_TRANSPORT_EXACT;
        if (known && !materialFaceOpen(donorMaterial, face ^ 1)) continue;

        RadianceInterval value;
        if (!readBoundedSecondaryInterval(texelFetch(SECONDARY_INPUT, donor, 0), bound, value)) return false;
        addSecondaryIntervalProduct(sum, known ? coefficient : vec3(0.0), coefficient, value);
    }
    return validSecondaryInterval(sum);
}

bool iterateSecondaryInterval(ivec3 cell, out vec4 stored) {
    stored = vec4(0.0);
    if (!secondaryCellInSolveDomain(cell)) return true;

    float bound = secondaryFieldBound();
    RadianceInterval interval;
    if (!currentSecondaryImage(cell, bound, false, interval)) return false;
    interval.upper = min(interval.upper, vec3(bound));
    if (!validSecondaryInterval(interval)) return false;
    stored = packSecondaryInterval(interval);
    return validStoredSecondaryInterval(stored);
}
