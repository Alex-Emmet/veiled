#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#define SECONDARY_INPUT veiledSecondaryATex
#include "/lib/lpv/secondary_transport.glsl"
#include "/lib/lpv/secondary_reduce.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

bool boundSecondaryResidual(ivec3 cell, out float residual, out float storageDelta) {
    residual = storageDelta = 0.0;
    vec3 stored = readSecondaryInput(cell);
    if (!validSecondaryNumber(stored)) return false;

    uint receiver;
    if (!secondaryTransportReceiver(cell, receiver)) {
        residual = storageDelta = secondaryMaximum(stored);
        return true;
    }

    vec3 seed = texelFetch(veiledSecondarySeedTex, cell, 0).rgb;
    vec3 coefficient = secondaryTransportCoefficient(receiver);
    if (!validSecondaryNumber(seed) || !secondaryTransportRowBoundValid(coefficient)) return false;

    precise vec3 gathered = vec3(0.0);
    vec3 lower = vec3(0.0);
    vec3 upper = vec3(0.0);
    for (int face = 0; face < 6; ++face) {
        ivec3 donor = cell + lpvNeighbors[face];
        if (!secondaryTransportDonor(donor, receiver, face)) continue;
        vec3 value = readSecondaryInput(donor);
        if (!validSecondaryNumber(value)) return false;

        gathered += value;
        precise vec3 lowerSum = lower + value;
        precise vec3 upperSum = upper + value;
        if (!validSecondaryNumber(upperSum)) return false;
        lower = lowerSecondaryBound(lowerSum);
        upper = upperSecondaryBound(upperSum);
        if (!validSecondaryNumber(upper)) return false;
    }

    precise vec3 lowerProduct = lower * coefficient;
    precise vec3 upperProduct = upper * coefficient;
    if (!validSecondaryNumber(upperProduct)) return false;
    precise vec3 lowerUpdate = seed + lowerSecondaryBound(lowerProduct);
    precise vec3 upperUpdate = seed + upperSecondaryBound(upperProduct);
    if (!validSecondaryNumber(upperUpdate)) return false;
    precise vec3 lowerError = abs(lowerSecondaryBound(lowerUpdate) - stored);
    precise vec3 upperError = abs(upperSecondaryBound(upperUpdate) - stored);
    vec3 bound = upperSecondaryBound(max(lowerError, upperError));
    vec3 next = secondaryStoredValue(secondaryUpdate(gathered, coefficient, seed));
    if (!validSecondaryNumber(bound) || !validSecondaryNumber(next)) return false;
    residual = secondaryMaximum(bound);
    storageDelta = secondaryMaximum(abs(next - stored));
    return true;
}

void main() {
    if ((readDirectStatus(directReuse) & directReuseSecondary) != 0u) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    float residual = 0.0, storageDelta = 0.0;
    if (currentSecondaryRepairMatches()) {
        if (all(equal(cell, ivec3(0)))) writeDirectStatus(directValidatedFrame, uint(frameCounter));
        vec4 stored = texelFetch(SECONDARY_INPUT, cell, 0);
        RadianceInterval interval;
        if (readBoundedSecondaryInterval(stored, secondaryFieldBound(), interval)) residual = stored.a;
        else rejectSecondaryEnclosure();
    } else {
        if (readDirectStatus(directEnclosureFailure) != 0u) return;
        if (!boundSecondaryResidual(cell, residual, storageDelta)) flagDirectStatus(directInvalidNumeric);
    }
    reduceSecondaryMaximum(residual, directResidualMaximum);
    barrier();
    reduceSecondaryMaximum(storageDelta, directStorageDeltaMaximum);
}
#endif
