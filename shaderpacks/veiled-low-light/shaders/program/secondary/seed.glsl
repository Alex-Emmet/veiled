#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#include "/lib/options.glsl"
#include "/lib/skylight.glsl"
#include "/lib/lpv/block_shadow.glsl"
#include "/lib/lpv/secondary_reduce.glsl"
#include "/lib/lpv/secondary_domain.glsl"
#include "/lib/lpv/interval.glsl"
#include "/lib/lpv/optical_changes.glsl"
#include "/lib/scene/cube_faces.glsl"
#include "/lib/color.glsl"
#include "/lib/lpv/secondary_material.glsl"
#ifdef DIRECTIONAL_LIGHTING
#include "/lib/lighting/celestial_direct.glsl"
#include "/lib/shadow/filter.glsl"
#include "/lib/shadow/bias.glsl"
#include "/lib/cloudShadow.glsl"
#include "/lib/pipeline/generated_runtime_parameters.glsl"
#endif

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;
layout(rgba32f) uniform image3D veiledLightingData;

struct SecondarySeedParts {
    vec3 localLight;
    vec3 skyWeight;
    vec3 celestial;
    uint flags;
    uint environmentDependencies;
};

#ifdef DIRECTIONAL_LIGHTING
// Point-sampled shadow-map and cloud visibility of the active celestial source; known is false outside full map coverage.
vec3 patchCelestialVisibility(vec3 player, vec3 normal, vec3 light, float facing, out bool known) {
    known = false;
    vec3 raster = projectPlayerToShadow(player);
    float texel = shadowWorldTexel(raster.xy);
    if (texel <= 0.0 || shadowCasterCoverage(player) < 1.0) return vec3(0.0);

    vec3 offset = normal * (texel * veiledShadowNormalBiasValue() * sqrt(1.0 - facing * facing))
        + light * (texel * SHADOW_LIGHT_BIAS_TEXELS);
    offset *= min(1.0, 0.12 / max(length(offset), 1e-6));
    vec3 anchor = projectPlayerToShadow(player + offset);
    vec2 extent = vec2(textureSize(shadowtex0, 0));
    if (shadowMapCoverage(anchor, extent, 0.0) < 1.0) return vec3(0.0);

    bool complete = true;
    vec4 visibility = compareShadowTexel(ivec2(anchor.xy * extent), extent, anchor, vec2(0.0),
        2.0 / 65535.0, true, complete);
    known = complete;
    return visibility.rgb * cloudTransmissionForPlayer(player, light);
}

// Celestial irradiance over pi at a patch; an unavailable active-source visibility keeps the ambient-only model.
vec3 patchCelestialIrradiance(vec3 point, vec3 normal) {
    vec3 normalView = transpose(mat3(gbufferModelViewInverse)) * normal;
    vec3 activeLightView, primary, secondary;
    veiledCelestialDirect(normalView, activeLightView, primary, secondary);
    vec3 light = worldDirectionFromView(activeLightView);
    float facing = dot(normal, light);
    if (max(primary.r, max(primary.g, primary.b)) <= 0.0 || facing <= 0.0) return secondary;
    bool known;
    vec3 visibility = patchCelestialVisibility(playerFromLpv(point), normal, light, facing, known);
    return secondary + (known ? primary * visibility : vec3(0.0));
}
#endif

vec3 sampledPatchReflectance(int materialId, VeiledPhysicalMaterial material, mat3x2 baseFrame, mat3x2 overlayFrame,
        bool cutoutBase, bool hasOverlay, vec3 baseTint, vec3 overlayTint) {
    bool mapped = material.lookup == veiledMappedMaterialLookup;
    vec3 constantRetention = secondaryDiffuseRetention(material);
    vec3 reflectance = vec3(0.0);
    for (int sampleIndex = 0; sampleIndex < 4; sampleIndex++) {
        vec3 point = vec3(1.0, 0.25 + 0.5 * float(sampleIndex & 1), 0.25 + 0.5 * float(sampleIndex >> 1));
        vec2 uv = baseFrame * point;
        vec3 tint = baseTint;
        vec4 sampleColor;
        bool overlayCovered = false;
        if (hasOverlay) {
            vec2 overlayUv = overlayFrame * point;
            sampleColor = textureLod(veiledBlockAtlas, overlayUv, 0.0);
            overlayCovered = veiledCoveredByCutout(sampleColor.a, veiledTerrainCutout);
            if (overlayCovered) {
                uv = overlayUv;
                tint = overlayTint;
            }
        }
        if (!overlayCovered) {
            sampleColor = textureLod(veiledBlockAtlas, uv, 0.0);
            if (cutoutBase && !veiledCoveredByCutout(sampleColor.a, veiledTerrainCutout)) continue;
        }
        vec3 retained = mapped ? secondaryMappedDiffuseRetention(materialId, material, uv) : constantRetention;
        reflectance += 0.25 * toLinear(sampleColor.rgb * tint) * retained;
    }
    return reflectance;
}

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

    int materialId = int(opticalMaterialId(solid));
    VeiledPhysicalMaterial material = veiledPhysicalMaterial(materialId);
    // Constant material retention factors out of the host-integrated mean.
    uvec4 prepared = texelFetch(veiledSceneCubeFacesTex, ivec2(int(VEILED_SCENE_TERRAIN_ALBEDO) + bakedFace, cube - 1), 0);
    if (prepared.a == 1u && material.lookup != veiledMappedMaterialLookup) {
        albedo = uintBitsToFloat(prepared.rgb) * secondaryDiffuseRetention(material);
        return all(greaterThanEqual(albedo, vec3(0.0))) && all(lessThanEqual(albedo, vec3(1.0)))
            ? 0u : directInvalidNumeric;
    }

    bool hasOverlay = (layer & VEILED_SCENE_TERRAIN_PLANAR_OVERLAY) != 0u;
    uint tintFlags = VEILED_SCENE_TERRAIN_TINTED | VEILED_SCENE_TERRAIN_PLANAR_OVERLAY_TINTED;
    vec3 tint = (layer & tintFlags) != 0u ? opticalCellTint(solid) : vec3(1.0);
    vec3 baseTint = (layer & VEILED_SCENE_TERRAIN_TINTED) != 0u ? tint : vec3(1.0);
    vec3 overlayTint = (layer & VEILED_SCENE_TERRAIN_PLANAR_OVERLAY_TINTED) != 0u ? tint : vec3(1.0);
    mat3x2 uvFrame = veiledSceneUvFrame(bakedFace, cube, false);
    mat3x2 overlayFrame = mat3x2(0.0);
    if (hasOverlay) overlayFrame = veiledSceneUvFrame(bakedFace, cube, true);

    albedo = sampledPatchReflectance(materialId, material, uvFrame, overlayFrame, false, hasOverlay, baseTint, overlayTint);
    return all(greaterThanEqual(albedo, vec3(0.0))) && all(lessThanEqual(albedo, vec3(1.0)))
        ? 0u : directInvalidNumeric;
}

const int lpvFaceDirections[6] = int[6](5, 4, 1, 0, 3, 2);

int closedBoundaryFace(uint material) {
    uint faces = materialFaces(material);
    for (int face = 0; face < 6; ++face) {
        if (faces == (1u << uint(face))) return face;
    }
    return -1;
}

// Reads one host-compiled boundary-plane patch: side 0 lies on the closed cell face, side 1 faces the cell interior.
uint boundaryPatch(ivec3 cell, uint material, int side, bool readReflectance, out vec3 albedo, out float plane) {
    albedo = vec3(0.0);
    plane = 0.0;
    int closed = closedBoundaryFace(material);
    uint data = opticalSceneCell(cell);
    int cube = int((data >> VEILED_SCENE_CUBE_SHIFT) & VEILED_SCENE_CUBE_MASK);
    if (closed < 0 || cube == 0 || cube > int(VEILED_SCENE_CUBE_CAPACITY)) return directUnsupportedTopology;
    uvec4 mesh = texelFetch(veiledSceneCubeFacesTex, ivec2(int(VEILED_SCENE_TERRAIN_HEADER), cube - 1), 0);
    uint generation = (data >> VEILED_SCENE_CUBE_GENERATION_SHIFT) & VEILED_SCENE_CUBE_GENERATION_MASK;
    if (mesh.b != generation) return directGenerationMismatch;

    int texel = int(VEILED_SCENE_TERRAIN_PATCH) + 4 * side;
    uvec4 geometry = texelFetch(veiledSceneCubeFacesTex, ivec2(texel, cube - 1), 0);
    uvec4 reflectance = texelFetch(veiledSceneCubeFacesTex, ivec2(texel + 1, cube - 1), 0);
    // The compiled blocking plane must be the face the discrete transport model closes.
    int outward = lpvFaceDirections[closed];
    int expected = side == 0 ? outward : (outward ^ 1);
    if (geometry.a != 1u || reflectance.a != 1u || int(geometry.g) != expected) return directUnsupportedTopology;
    albedo = uintBitsToFloat(reflectance.rgb);
    plane = uintBitsToFloat(geometry.r);
    bool valid = all(greaterThanEqual(albedo, vec3(0.0))) && all(lessThanEqual(albedo, vec3(1.0)))
        && plane >= 0.0 && plane <= 1.0;
    if (!valid) return directInvalidNumeric;
    if (!readReflectance) return 0u;

    int materialId = int(opticalMaterialId(cell));
    VeiledPhysicalMaterial physical = veiledPhysicalMaterial(materialId);
    if (physical.lookup == veiledMappedMaterialLookup) {
        vec4 first = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, ivec2(texel + 2, cube - 1), 0));
        vec2 last = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, ivec2(texel + 3, cube - 1), 0).rg);
        mat3x2 frame = mat3x2(first.xy, first.zw - first.xy, last - first.xy);
        albedo = sampledPatchReflectance(materialId, physical, frame, mat3x2(0.0),
            (geometry.b & VEILED_SCENE_TERRAIN_CUTOUT) != 0u, false, vec3(1.0), vec3(1.0));
    } else {
        albedo *= secondaryDiffuseRetention(physical);
    }
    return all(greaterThanEqual(albedo, vec3(0.0))) && all(lessThanEqual(albedo, vec3(1.0)))
        ? 0u : directInvalidNumeric;
}

bool boundaryPatchesAdmitted(ivec3 cell, uint material) {
    vec3 albedo;
    float plane;
    return materialShape(material) == OPTICAL_BOUNDARY_PLANE
        && boundaryPatch(cell, material, 0, false, albedo, plane) == 0u
        && boundaryPatch(cell, material, 1, false, albedo, plane) == 0u;
}

uint secondaryTopologyFlags(ivec3 cell, uint material) {
    if (!opticalCellKnown(cell)) return directMissingBaseline;
    if (materialTransportKind(material) != OPTICAL_TRANSPORT_EXACT) return directUnsupportedTopology;
    // The thin torch stem does not close any diffusion face, and boundary planes carry compiled patches.
    bool admitted = (materialShape(material) == OPTICAL_FLOOR_TORCH || boundaryPatchesAdmitted(cell, material))
        && directBakedGeometry(cell, material) == directBakedMesh;
    return directGeometryFlags(cell, material, admitted ? directBakedMesh : directNoBakedGeometry);
}

uint seedSurfacePatch(vec3 point, vec3 normal, vec3 reflectance, inout SecondarySeedParts parts, uint skyLevel,
        bool local) {
    if (skyLevel == 15u) {
        parts.environmentDependencies |= secondaryEnvironmentSky;
#ifdef DIRECTIONAL_LIGHTING
        parts.environmentDependencies |= secondaryEnvironmentCelestial;
        parts.celestial += reflectance * patchCelestialIrradiance(point, normal) / 6.0;
#endif
    }
    if (!local) return 0u;
    DirectLightReceiver surface = DirectLightReceiver(normal, normal, vec3(0.0), veiledPhysicalMaterial(0));
    DirectLightingResult incident = evaluateDirectLighting(playerFromLpv(point), surface, directNoActorScope,
        veiledReferenceDirectSampling());
    if ((incident.flags | incident.approximateFlags) != 0u) return incident.flags | incident.approximateFlags | directIncompleteRay;
    parts.localLight += reflectance * incident.irradiance / (veiledPi * 6.0);
    if (skyLevel == 15u) parts.skyWeight += reflectance * (0.5 + 0.5 * normal.y) / 6.0;
    return 0u;
}

// With local false, only the per-frame celestial term is evaluated for a cell whose local parts are cached.
SecondarySeedParts secondarySeedForCell(ivec3 cell, bool local) {
    SecondarySeedParts parts = SecondarySeedParts(vec3(0.0), vec3(0.0), vec3(0.0), 0u, 0u);
    uint receiver = opticalMaterial(cell);
    parts.flags = secondaryTopologyFlags(cell, receiver);
    if (parts.flags != 0u || materialFaces(receiver) == 63u) return parts;

    uint skyLevel = (opticalSceneCell(cell) >> VEILED_SCENE_SKY_LIGHT_SHIFT) & 15u;
    bool boundary = materialShape(receiver) == OPTICAL_BOUNDARY_PLANE;
    for (int face = 0; face < 6; ++face) {
        vec3 normal = -vec3(lpvNeighbors[face]);
        ivec3 solid = cell;
        vec3 reflectance;
        vec3 offset = vec3(0.5) + 0.5 * normal;
        if (!materialFaceOpen(receiver, face)) {
            if (!boundary) continue;
            float plane;
            parts.flags = boundaryPatch(cell, receiver, 1, true, reflectance, plane);
            offset[face / 2] = plane;
        } else {
            solid += lpvNeighbors[face];
            uint material = opticalMaterial(solid);
            parts.flags = secondaryTopologyFlags(solid, material);
            if (parts.flags != 0u) return parts;
            if (materialFaceOpen(material, face ^ 1) || materialEmissionLevel(material) != 0u) continue;
            if (all(equal(materialReflectance(material), vec3(0.0)))) continue;

            if (materialShape(material) == OPTICAL_BOUNDARY_PLANE) {
                float plane;
                parts.flags = boundaryPatch(solid, material, 0, true, reflectance, plane);
                offset[face / 2] = plane;
            } else {
                parts.flags = diffuseFaceColor(solid, face ^ 1, reflectance);
            }
        }
        if (parts.flags != 0u) return parts;
        if (all(equal(reflectance, vec3(0.0)))) continue;

        parts.flags = seedSurfacePatch(vec3(solid) + offset + lightReceiverOffset * normal, normal, reflectance,
            parts, skyLevel, local);
        if (parts.flags != 0u) return parts;
    }
    return parts;
}

void main() {
    uint reuse = readSecondaryWork(directReuse);
    if ((reuse & directReuseSecondary) != 0u) return;
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    ivec3 world = cell + cameraPositionInt - lpvSize / 2;
    bool evaluate = directScenePublished(frameCounter) && secondaryCellInSolveDomain(cell);
    // Patches can sit in neighboring cells and the dirty region uses cell coordinates.
    const int seedGuard = secondarySeedDependencyGuard;
    bool unchanged = previousSecondary(directSceneGeneration) == uint(veiledOpticalHistoryGeneration);
    bool outsideChanges = unchanged || !opticalBoundsChanged(world - seedGuard, world + seedGuard);
    bool cutoutDependent = readDirectStatus(directCutoutDependency) != 0u
        && !cutoutOwnerBoxCertifiedEmpty(cell - seedGuard, cell + seedGuard);

    // The solver occupies the first slab. Each remaining slab wraps in world space.
    ivec3 wrapped = lpvWrappedWorldCell(world, LPV_SIZE);
    ivec3 localSlot = wrapped + ivec3(LPV_SIZE, 0, 0);
    ivec3 skySlot = wrapped + ivec3(2 * LPV_SIZE, 0, 0);
    SecondarySeedParts parts = SecondarySeedParts(vec3(0.0), vec3(0.0), vec3(0.0), 0u, 0u);
    bool pending = false;
    if (evaluate) {
        vec4 cachedLocal = vec4(0.0);
        bool inPreviousSolve = false;
        if ((reuse & directReuseCleanSeeds) != 0u) {
            ivec3 previousCell = world - previousSecondaryOrigin() + lpvSize / 2;
            ivec4 previousBounds = ivec4((uvec4(previousSecondary(directDomainStamp))
                >> uvec4(0u, 8u, 16u, 24u)) & 255u) - 1;
            inPreviousSolve = secondaryCellInSolveDomain(previousCell, previousBounds);
            if (inPreviousSolve && outsideChanges && !cutoutDependent) {
                cachedLocal = imageLoad(veiledLightingData, localSlot);
            }
        }

        bool cached = cachedLocal.a == 1.0;
        vec4 cachedSky = cached ? imageLoad(veiledLightingData, skySlot) : vec4(0.0);
        uint cachedDependencies = uint(cachedSky.a);
        bool attempted = cachedLocal.a != 0.0;
        bool refreshChangedFootprint = inPreviousSolve && !outsideChanges;
        // Throttle new residency. Previously covered animated patches refresh before their next atlas update.
        ivec3 brick = lightingBrick(world);
        uint phase = (uint(brick.x) ^ uint(brick.y) ^ uint(brick.z)) & 3u;
        pending = !attempted && !refreshChangedFootprint && !cutoutDependent
            && veiledInteractiveView && LPV_SIZE != VEILED_LPV_REFERENCE_SIZE && phase != (uint(frameCounter) & 3u);
        if (cachedLocal.a < 0.0) {
            parts.flags = uint(-cachedLocal.a);
        } else if (!pending) {
#ifdef DIRECTIONAL_LIGHTING
            if (!cached || (cachedDependencies & secondaryEnvironmentCelestial) != 0u)
                parts = secondarySeedForCell(cell, !cached);
#else
            if (!cached) parts = secondarySeedForCell(cell, true);
#endif
        }
        if (cached) {
            parts.localLight = cachedLocal.rgb;
            parts.skyWeight = cachedSky.rgb;
            parts.environmentDependencies |= cachedDependencies;
        } else {
            float status = pending ? 0.0 : (parts.flags == 0u ? 1.0 : -float(parts.flags));
            imageStore(veiledLightingData, localSlot, vec4(parts.localLight, status));
            if (status == 1.0) imageStore(veiledLightingData, skySlot,
                vec4(parts.skyWeight, float(parts.environmentDependencies)));
        }
    } else {
        imageStore(veiledLightingData, localSlot, vec4(0.0));
    }

    if (pending) imageAtomicOr(veiledDirectStatus, ivec2(secondaryPendingSeeds, secondaryWorkRow), 1u);
    if (pending || parts.flags != 0u) parts.environmentDependencies |= secondaryEnvironmentUnknown;
    if (parts.environmentDependencies != 0u) {
        imageAtomicOr(veiledDirectStatus, ivec2(secondaryEnvironmentDependencies, secondaryWorkRow),
            parts.environmentDependencies);
    }
    vec3 seed = parts.flags == 0u ? parts.localLight + parts.skyWeight * skyIrradiance() + parts.celestial : vec3(0.0);
    if (parts.flags != 0u) flagDirectStatus(parts.flags);
    vec4 stored = !pending && parts.flags == 0u ? vec4(secondaryStoredValue(seed), 0.0)
        : packSecondaryInterval(RadianceInterval(vec3(0.0), vec3(secondarySeedBound())));
    imageStore(veiledLightingData, cell, stored);
    reduceSecondaryMaximum(secondaryMaximum(seed), directSeedMaximum);
}
#endif
