#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/block_shadow.glsl"
#include "/lib/lpv/secondary_reduce.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
layout(rgba16f) uniform writeonly image3D veiledSecondarySeed;

vec3 secondarySeedForCell(ivec3 cell, out bool complete) {
    complete = true;
    uint receiver = sampledMaterial(cell);
    if (!secondaryCellInSolveDomain(cell) || materialFaces(receiver) == 63u) return vec3(0.0);

    vec3 seed = vec3(0.0);
    for (int face = 0; face < 6; ++face) {
        if (!materialFaceOpen(receiver, face)) continue;
        ivec3 solid = cell + lpvNeighbors[face];
        uint material = sampledMaterial(solid);
        if (materialFaceOpen(material, face ^ 1) || materialEmissionLevel(material) != 0u) continue;
        vec3 reflectance = materialReflectance(material);
        if (all(equal(reflectance, vec3(0.0)))) continue;

        vec3 normal = -vec3(lpvNeighbors[face]);
        vec3 point = vec3(solid) + 0.5 + (0.5 + lightReceiverOffset) * normal;
        DirectResult incident = evaluateDirectIrradiance(playerFromLpv(point), normal);
        if (!incident.complete) {
            complete = false;
            return vec3(0.0);
        }
        // Average the reflected radiance over the six possible faces.
        seed += reflectance * incident.irradiance / (3.141592653589793 * 6.0);
    }
    return seed;
}

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    vec3 seed = vec3(0.0);
    if (opticalBaselineDescriptorMatches() && readDirectStatus(directSourceFlags) == 0u) {
        bool complete;
        seed = secondarySeedForCell(cell, complete);
        if (!complete) flagDirectStatus(directIncompleteRay);
    }
    imageStore(veiledSecondarySeed, cell, vec4(seed, 0.0));
    reduceSecondaryMaximum(secondaryMaximum(seed), directSeedMaximum);
}
#endif
