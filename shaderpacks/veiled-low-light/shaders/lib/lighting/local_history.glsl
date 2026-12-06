#ifndef VEILED_LOCAL_HISTORY_GLSL
#define VEILED_LOCAL_HISTORY_GLSL

#include "/lib/lighting/local_history_descriptor.glsl"
#include "/lib/lighting/optical_history_inputs.glsl"
#include "/lib/lpv/direct_domain.glsl"
#include "/lib/lpv/optical_changes.glsl"
#include "/lib/pipeline/coordinates.glsl"
#include "/lib/temporal/validation.glsl"
#include "/lib/temporal/reprojection.glsl"
#include "/lib/scene/actor_dependencies.glsl"

const uint localDirectComplete = 1u;
const uint localHistoryTrusted = 2u;
const uint localActorIncomplete = 4u;
const uint localActorReactive = 8u;

struct OpaqueLocalReceiver {
    vec3 positionView;
    vec3 point;
    vec3 geometricNormal;
    vec3 shadingNormal;
    vec4 albedoAo;
    float material;
    float blockLight;
};

struct OpaqueLocalHistory {
    vec4 estimate;
    vec2 moments;
    ReflectionDependencies dependencies;
};

float veiledLocalAppearance(vec4 albedoAo) {
    const uint width = VEILED_LOCAL_HISTORY_APPEARANCE_BITS;
    float maximum = float((1u << width) - 1u);
    uvec4 bits = uvec4(floor(clamp(albedoAo, 0.0, 1.0) * maximum + 0.5));
    return float(bits.x | (bits.y << width) | (bits.z << (2u * width)) | (bits.w << (3u * width)));
}

bool veiledLoadLocalReceiver(ivec2 pixel, ivec2 extent, out OpaqueLocalReceiver receiver) {
    vec4 material = texelFetch(colortex26, pixel, 0);
#ifdef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
    material = vec4(material.yz, -material.x, material.w);
#endif
    if (!finiteVector(material) || !veiledLocalReceiverTag(material.z)) return false;
    vec4 geometry = texelFetch(colortex9, pixel, 0);
    float depth = texelFetch(depthtex1, pixel, 0).r;
    if (!finiteVector(geometry) || geometry.w != staticSurfacePolicy || !(depth < 1.0)
            || abs(geometry.z - depth) > 2.0 * surfaceDepthIdentityTolerance) return false;

    vec3 view = viewPointAtDepth((vec2(pixel) + 0.5) / vec2(extent), depth);
    vec4 albedoAo = texelFetch(colortex25, pixel, 0);
    if (!finiteVector(vec4(view, 1.0)) || !finiteVector(albedoAo) || view.z >= 0.0) return false;
    receiver = OpaqueLocalReceiver(view, playerPointFromView(view), decodeOctNormal(geometry.xy),
        decodeOctNormal(material.xy), albedoAo, material.z, material.w);
    return true;
}

ReflectionActorJournal veiledLocalActorJournal() {
#ifdef VEILED_ACTOR_SHADOWS_ACTIVE
    return veiledReflectionActorJournal();
#else
    return ReflectionActorJournal(ivec3(0), 0u, 0u, 0u, true);
#endif
}

ReflectionDependencies veiledLocalDependencyRegion(OpaqueLocalReceiver receiver) {
    vec3 point = receiver.point + receiver.geometricNormal * lightReceiverOffset;
    return veiledReflectionRegion(point, point, directDiscoveryRadius);
}

bool veiledEncodeLocalRegion(ReflectionDependencies region, ivec3 origin, out vec2 packedCells) {
    packedCells = vec2(-1.0);
    if (!region.complete) return false;
    ivec3 lower = region.minimumCell - origin;
    ivec3 upper = region.maximumCell - origin;
    if (any(lessThan(lower, ivec3(0))) || any(greaterThan(upper, ivec3(VEILED_REFLECTION_DEPENDENCY_AXIS_MASK)))
            || any(greaterThan(lower, upper))) return false;
    packedCells = vec2(veiledPackDependencyCell(uvec3(lower)), veiledPackDependencyCell(uvec3(upper)));
    return true;
}

#ifdef VEILED_READ_LOCAL_HISTORY
uniform vec2 veiledLocalHistoryPreviousJitter;
uniform vec4 veiledLocalHistoryCameraDelta;

bool veiledLocalOpticalDependenciesUnchanged(ReflectionDependencies region) {
    if (!region.complete) return false;

    uint previous = readLightingStatus(veiledLocalHistoryRow(frameCounter - 1), localHistoryOpticalRevision);
    uint current = uint(veiledOpticalVisibilityRevision);
    return previous == current || (current == previous + 1u && opticalVisibilityFootprintKnown()
        && !opticalVisibilityBoundsChanged(region.minimumCell, region.maximumCell));
}

bool veiledPreviousLocalHistory(OpaqueLocalReceiver receiver, ivec2 extent, ReflectionActorJournal journal,
        ReflectionDependencies currentRegion, out OpaqueLocalHistory history) {
    if (!journal.complete || !veiledLocalHistoryMatches(extent)) return false;
    vec2 previousUv;
    float previousDepth;
    if (!reprojectStaticSurface(receiver.positionView, veiledLocalHistoryPreviousJitter, veiledLocalHistoryCameraDelta,
            previousUv, previousDepth)) return false;
    ivec2 pixel = ivec2(previousUv * vec2(extent));
    vec4 estimate = texelFetch(colortex28, pixel, 0);
    estimate.a = veiledLocalHistoryAge(estimate.a);
    if (!finiteVector(estimate) || estimate.a < 1.0 || estimate.a > float(VEILED_LOCAL_HISTORY_MAX_AGE)) return false;

    vec4 geometry = texelFetch(colortex30, pixel, 0);
    vec4 shading = texelFetch(colortex31, pixel, 0);
    if (!finiteVector(geometry) || !finiteVector(shading) || shading.z != receiver.material
            || abs(previousDepth - geometry.z) > max(0.004, 0.003 * previousDepth)
            || dot(decodeOctNormal(geometry.xy), receiver.geometricNormal) < 0.99
            || dot(decodeOctNormal(shading.xy), receiver.shadingNormal) < 0.99) return false;
    vec4 moments = texelFetch(colortex29, pixel, 0);
    if (!finiteVector(moments) || moments.z != veiledLocalAppearance(receiver.albedoAo)) return false;

    if (!veiledValidDependencyCell(geometry.w) || !veiledValidDependencyCell(shading.w)) return false;
    ivec3 origin = veiledPreviousLocalDependencyOrigin();
    ivec3 minimumCell = veiledUnpackDependencyCell(geometry.w) + origin;
    ivec3 maximumCell = veiledUnpackDependencyCell(shading.w) + origin;
    ReflectionDependencies previous = ReflectionDependencies(minimumCell, maximumCell,
        all(lessThanEqual(minimumCell, maximumCell)));
    currentRegion = veiledUnionDependencies(currentRegion, previous);
    if (!veiledLocalOpticalDependenciesUnchanged(currentRegion)) return false;
#ifdef VEILED_ACTOR_SHADOWS_ACTIVE
    if (!veiledActorDependenciesUnchanged(journal, moments.w, currentRegion, 0u)) return false;
#endif
    vec2 packedCells;
    if (!veiledEncodeLocalRegion(currentRegion, veiledLocalDependencyOrigin(), packedCells)) return false;
    history = OpaqueLocalHistory(estimate, moments.xy, currentRegion);
    return true;
}
#endif

#endif
