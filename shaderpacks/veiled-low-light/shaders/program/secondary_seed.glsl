#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/lpv/block_shadow.glsl"
#include "/lib/lpv/secondary_reduce.glsl"
#include "/lib/scene/cube_faces.glsl"
#include "/lib/color.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
layout(rgba16f) uniform writeonly image3D veiledSecondarySeed;

vec3 diffuseFaceColor(ivec3 solid, int face, vec3 reflectance) {
    if (!opticalCellKnown(solid)) return reflectance;
    uint data = opticalSceneCell(solid);
    int cube = int((data >> VEILED_SCENE_CUBE_SHIFT) & VEILED_SCENE_CUBE_MASK);
    if (cube == 0 || cube > int(VEILED_SCENE_CUBE_CAPACITY)) return reflectance;
    ivec2 header = ivec2(int(VEILED_SCENE_TERRAIN_HEADER), cube - 1);
    if (texelFetch(veiledSceneCubeFacesTex, header, 0).r != 0u) return reflectance;

    const int bakedFaces[6] = int[6](5, 4, 1, 0, 3, 2);
    mat3x2 uvFrame = veiledSceneUvFrame(bakedFaces[face], cube);
    vec2 uv = uvFrame * vec3(1.0, 0.25, 0.25);
    vec2 du = 0.5 * uvFrame[1], dv = 0.5 * uvFrame[2];
    return 0.25 * (toLinear(textureLod(veiledBlockAtlas, uv, 0.0).rgb)
        + toLinear(textureLod(veiledBlockAtlas, uv + du, 0.0).rgb)
        + toLinear(textureLod(veiledBlockAtlas, uv + dv, 0.0).rgb)
        + toLinear(textureLod(veiledBlockAtlas, uv + du + dv, 0.0).rgb));
}

vec3 secondarySeedForCell(ivec3 cell, out bool complete) {
    complete = true;
    if (!secondaryCellInSolveDomain(cell) || !opticalCellKnown(cell)) return vec3(0.0);
    uint receiver = opticalMaterial(cell);
    if (materialFaces(receiver) == 63u) return vec3(0.0);

    vec3 seed = vec3(0.0);
    for (int face = 0; face < 6; ++face) {
        if (!materialFaceOpen(receiver, face)) continue;
        ivec3 solid = cell + lpvNeighbors[face];
        uint material = opticalMaterial(solid);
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
        if (all(equal(incident.irradiance, vec3(0.0)))) continue;
        // Average the reflected radiance over the six possible faces.
        seed += diffuseFaceColor(solid, face ^ 1, reflectance) * incident.irradiance / (3.141592653589793 * 6.0);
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
