#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/skylight.glsl"
#include "/lib/lpv/block_shadow.glsl"
#include "/lib/lpv/secondary_reduce.glsl"
#include "/lib/lpv/interval.glsl"
#include "/lib/scene/cube_faces.glsl"
#include "/lib/color.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
layout(rgba32f) uniform image3D veiledSecondarySeed;

struct SecondarySeedParts {
    vec3 localLight;
    vec3 skyWeight;
    uint flags;
};

uint diffuseFaceColor(ivec3 solid, int face, out vec3 albedo) {
    uint data = opticalSceneCell(solid);
    int cube = int((data >> VEILED_SCENE_CUBE_SHIFT) & VEILED_SCENE_CUBE_MASK);
    if (cube == 0 || cube > int(VEILED_SCENE_CUBE_CAPACITY)) return directUnsupportedTopology;
    ivec2 header = ivec2(int(VEILED_SCENE_TERRAIN_HEADER), cube - 1);
    uvec4 mesh = texelFetch(veiledSceneCubeFacesTex, header, 0);
    uint generation = (data >> VEILED_SCENE_CUBE_GENERATION_SHIFT) & VEILED_SCENE_CUBE_GENERATION_MASK;
    if (mesh.b != generation) return directGenerationMismatch;

    const int bakedFaces[6] = int[6](5, 4, 1, 0, 3, 2);
    int bakedFace = bakedFaces[face];
    uint layer = veiledSceneFaceLayers(bakedFace, cube);
    uint enabled = (data >> VEILED_SCENE_TERRAIN_CULL_SHIFT) & 63u;
    if ((layer & VEILED_SCENE_TERRAIN_PLANAR_VALID) == 0u || (enabled & (1u << bakedFace)) == 0u)
        return directUnsupportedTopology;

    bool hasOverlay = (layer & VEILED_SCENE_TERRAIN_PLANAR_OVERLAY) != 0u;
    uint tintFlags = VEILED_SCENE_TERRAIN_TINTED | VEILED_SCENE_TERRAIN_PLANAR_OVERLAY_TINTED;
    vec3 tint = (layer & tintFlags) != 0u ? opticalCellTint(solid) : vec3(1.0);
    vec3 baseTint = (layer & VEILED_SCENE_TERRAIN_TINTED) != 0u ? tint : vec3(1.0);
    vec3 overlayTint = (layer & VEILED_SCENE_TERRAIN_PLANAR_OVERLAY_TINTED) != 0u ? tint : vec3(1.0);
    mat3x2 uvFrame = veiledSceneUvFrame(bakedFace, cube, false);
    mat3x2 overlayFrame;
    if (hasOverlay) overlayFrame = veiledSceneUvFrame(bakedFace, cube, true);

    albedo = vec3(0.0);
    for (int sampleIndex = 0; sampleIndex < 4; sampleIndex++) {
        vec3 point = vec3(1.0, 0.25 + 0.5 * float(sampleIndex & 1), 0.25 + 0.5 * float(sampleIndex >> 1));
        if (hasOverlay) {
            vec4 cutout = textureLod(veiledBlockAtlas, overlayFrame * point, 0.0);
            if (veiledCoveredByCutout(cutout.a, veiledTerrainCutout)) {
                albedo += 0.25 * toLinear(cutout.rgb * overlayTint);
                continue;
            }
        }
        albedo += 0.25 * toLinear(textureLod(veiledBlockAtlas, uvFrame * point, 0.0).rgb * baseTint);
    }
    return 0u;
}

uint secondaryTopologyFlags(ivec3 cell, uint material) {
    if (!opticalCellKnown(cell)) return directMissingBaseline;
    if (materialTransportKind(material) != OPTICAL_TRANSPORT_EXACT) return directUnsupportedTopology;
    // The thin torch stem does not close any diffusion face.
    uint geometry = materialShape(material) == OPTICAL_FLOOR_TORCH
        && directBakedGeometry(cell, material) == directBakedMesh ? directBakedMesh : directNoBakedGeometry;
    return directGeometryFlags(cell, material, geometry);
}

SecondarySeedParts secondarySeedForCell(ivec3 cell) {
    SecondarySeedParts parts = SecondarySeedParts(vec3(0.0), vec3(0.0), 0u);
    uint receiver = opticalMaterial(cell);
    parts.flags = secondaryTopologyFlags(cell, receiver);
    if (parts.flags != 0u || materialFaces(receiver) == 63u) return parts;

    uint skyLevel = (opticalSceneCell(cell) >> VEILED_SCENE_SKY_LIGHT_SHIFT) & 15u;
    for (int face = 0; face < 6; ++face) {
        if (!materialFaceOpen(receiver, face)) continue;
        ivec3 solid = cell + lpvNeighbors[face];
        uint material = opticalMaterial(solid);
        parts.flags = secondaryTopologyFlags(solid, material);
        if (parts.flags != 0u) return parts;
        if (materialFaceOpen(material, face ^ 1) || materialEmissionLevel(material) != 0u) continue;
        if (all(equal(materialReflectance(material), vec3(0.0)))) continue;

        vec3 reflectance;
        parts.flags = diffuseFaceColor(solid, face ^ 1, reflectance);
        if (parts.flags != 0u) return parts;
        if (all(equal(reflectance, vec3(0.0)))) continue;

        vec3 normal = -vec3(lpvNeighbors[face]);
        vec3 point = vec3(solid) + 0.5 + (0.5 + lightReceiverOffset) * normal;
        DirectLightReceiver surface = DirectLightReceiver(normal, normal, vec3(0.0), veiledPhysicalMaterial(0));
        DirectLightingResult incident = evaluateDirectLighting(playerFromLpv(point), surface);
        if (incident.flags != 0u) {
            parts.flags = incident.flags | directIncompleteRay;
            return parts;
        }
        parts.localLight += reflectance * incident.irradiance / (veiledPi * 6.0);
        if (skyLevel == 15u) parts.skyWeight += reflectance * (0.5 + 0.5 * normal.y) / 6.0;
    }
    return parts;
}

void main() {
    uint reuse = readDirectStatus(directReuse);
    if ((reuse & directReuseSecondary) != 0u) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    ivec3 world = cell + cameraPositionInt - lpvSize / 2;
    bool evaluate = opticalBaselineDescriptorMatches() && secondaryCellInSolveDomain(cell);
    const int seedGuard = int(directGuard) + 2;
    bool unchanged = readDirectStatus(directSceneGeneration) == uint(veiledOpticalHistoryGeneration);
    bool outsideChanges = any(lessThan(world, veiledDirtySeedMin - seedGuard))
        || any(greaterThan(world, veiledDirtySeedMax + seedGuard));

    // The solver occupies the first slab. Each remaining slab wraps in world space.
    ivec3 wrapped = world % lpvSize;
    wrapped += ivec3(lessThan(wrapped, ivec3(0))) * lpvSize;
    ivec3 localSlot = wrapped + ivec3(LPV_SIZE, 0, 0);
    ivec3 skySlot = wrapped + ivec3(2 * LPV_SIZE, 0, 0);
    SecondarySeedParts parts = SecondarySeedParts(vec3(0.0), vec3(0.0), 0u);
    if (evaluate) {
        bool cached = false;
        if ((reuse & directReuseCleanSeeds) != 0u && (unchanged || outsideChanges)) {
            ivec3 previousCell = world - directPublicationOrigin() + lpvSize / 2;
            ivec4 previousBounds = ivec4((uvec4(readDirectStatus(directDomainStamp))
                >> uvec4(0u, 8u, 16u, 24u)) & 255u) - 1;
            if (secondaryCellInSolveDomain(previousCell, previousBounds)) {
                vec4 local = imageLoad(veiledSecondarySeed, localSlot);
                cached = local.a == 1.0;
                if (cached) {
                    parts.localLight = local.rgb;
                    parts.skyWeight = imageLoad(veiledSecondarySeed, skySlot).rgb;
                }
            }
        }
        if (!cached) {
            parts = secondarySeedForCell(cell);
            bool exact = parts.flags == 0u;
            imageStore(veiledSecondarySeed, localSlot, vec4(parts.localLight, float(exact)));
            if (exact) imageStore(veiledSecondarySeed, skySlot, vec4(parts.skyWeight, 0.0));
        }
    } else {
        imageStore(veiledSecondarySeed, localSlot, vec4(0.0));
    }

    vec3 seed = parts.flags == 0u ? parts.localLight + parts.skyWeight * skyIrradiance() : vec3(0.0);
    if (parts.flags != 0u) flagDirectStatus(parts.flags);
    vec4 stored = parts.flags == 0u ? vec4(secondaryStoredValue(seed), 0.0)
        : packSecondaryInterval(RadianceInterval(vec3(0.0), vec3(secondarySeedBound())));
    imageStore(veiledSecondarySeed, cell, stored);
    reduceSecondaryMaximum(secondaryMaximum(seed), directSeedMaximum);
}
#endif
