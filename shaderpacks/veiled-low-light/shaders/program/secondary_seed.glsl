#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/skylight.glsl"
#include "/lib/lpv/block_shadow.glsl"
#include "/lib/lpv/secondary_reduce.glsl"
#include "/lib/scene/cube_faces.glsl"
#include "/lib/color.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
layout(rgba32f) uniform writeonly image3D veiledSecondarySeed;

vec3 diffuseFaceColor(ivec3 solid, int face, vec3 reflectance) {
    if (!opticalCellKnown(solid)) return reflectance;
    uint data = opticalSceneCell(solid);
    int cube = int((data >> VEILED_SCENE_CUBE_SHIFT) & VEILED_SCENE_CUBE_MASK);
    if (cube == 0 || cube > int(VEILED_SCENE_CUBE_CAPACITY)) return reflectance;
    ivec2 header = ivec2(int(VEILED_SCENE_TERRAIN_HEADER), cube - 1);
    uvec4 mesh = texelFetch(veiledSceneCubeFacesTex, header, 0);
    uint generation = (data >> VEILED_SCENE_CUBE_GENERATION_SHIFT) & VEILED_SCENE_CUBE_GENERATION_MASK;
    if (mesh.b != generation) {
        flagDirectStatus(directGenerationMismatch);
        return vec3(0.0);
    }
    if (mesh.r != 0u) return reflectance;

    const int bakedFaces[6] = int[6](5, 4, 1, 0, 3, 2);
    mat3x2 uvFrame = veiledSceneUvFrame(bakedFaces[face], cube);
    vec2 uv = uvFrame * vec3(1.0, 0.25, 0.25);
    vec2 du = 0.5 * uvFrame[1], dv = 0.5 * uvFrame[2];
    return 0.25 * (toLinear(textureLod(veiledBlockAtlas, uv, 0.0).rgb)
        + toLinear(textureLod(veiledBlockAtlas, uv + du, 0.0).rgb)
        + toLinear(textureLod(veiledBlockAtlas, uv + dv, 0.0).rgb)
        + toLinear(textureLod(veiledBlockAtlas, uv + du + dv, 0.0).rgb));
}

uint secondaryTopologyFlags(ivec3 cell, uint material) {
    // The thin torch stem does not close any diffusion face.
    bool torch = materialShape(material) == OPTICAL_FLOOR_TORCH && directUsesBakedFaces(cell, material);
    return directGeometryFlags(cell, material, torch);
}

vec3 secondarySeedForCell(ivec3 cell) {
    if (!secondaryCellInSolveDomain(cell)) return vec3(0.0);
    uint receiver = opticalMaterial(cell);
    uint flags = secondaryTopologyFlags(cell, receiver);
    if (flags != 0u) {
        flagDirectStatus(flags);
        return vec3(0.0);
    }
    if (materialFaces(receiver) == 63u) return vec3(0.0);

    vec3 seed = vec3(0.0);
    uint skyLevel = (opticalSceneCell(cell) >> VEILED_SCENE_SKY_LIGHT_SHIFT) & 15u;
    vec3 sky = skyLevel == 15u ? skyIrradiance() : vec3(0.0);
    for (int face = 0; face < 6; ++face) {
        if (!materialFaceOpen(receiver, face)) continue;
        ivec3 solid = cell + lpvNeighbors[face];
        uint material = opticalMaterial(solid);
        flags = secondaryTopologyFlags(solid, material);
        if (flags != 0u) {
            flagDirectStatus(flags);
            return vec3(0.0);
        }
        if (materialFaceOpen(material, face ^ 1) || materialEmissionLevel(material) != 0u) continue;
        vec3 reflectance = materialReflectance(material);
        if (all(equal(reflectance, vec3(0.0)))) continue;

        vec3 normal = -vec3(lpvNeighbors[face]);
        vec3 point = vec3(solid) + 0.5 + (0.5 + lightReceiverOffset) * normal;
        DirectResult incident = evaluateDirectIrradiance(playerFromLpv(point), normal);
        if (!incident.complete) {
            flagDirectStatus(incident.flags | directIncompleteRay);
            return vec3(0.0);
        }
        // An open skylight column supplies diffuse sky over the upper hemisphere.
        vec3 irradiance = incident.irradiance + (0.5 + 0.5 * normal.y) * sky;
        if (all(equal(irradiance, vec3(0.0)))) continue;
        seed += diffuseFaceColor(solid, face ^ 1, reflectance) * irradiance / (3.141592653589793 * 6.0);
    }
    return seed;
}

void main() {
    if ((readDirectStatus(directReuse) & directReuseSecondary) != 0u) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    vec3 seed = opticalBaselineDescriptorMatches() ? secondarySeedForCell(cell) : vec3(0.0);
    imageStore(veiledSecondarySeed, cell, vec4(secondaryStoredValue(seed), 0.0));
    reduceSecondaryMaximum(secondaryMaximum(seed), directSeedMaximum);
}
#endif
