#ifndef VEILED_REFLECTION_RECONSTRUCTION_GLSL
#define VEILED_REFLECTION_RECONSTRUCTION_GLSL

#include "/lib/reflection/sample_flags.glsl"
#include "/lib/reflection/guide.glsl"
#include "/lib/color.glsl"
#include "/lib/temporal/validation.glsl"
#include "/lib/pipeline/depth.glsl"
#include "/lib/atmosphere.glsl"

uniform bool veiledReflectionTargetsReady;
uniform sampler2D colortex9;
uniform sampler2D colortex25;
uniform sampler2D colortex26;
uniform sampler2D colortex27;
uniform sampler2D colortex28;
uniform sampler2D colortex29;
uniform sampler2D colortex30;
uniform sampler2D colortex31;
uniform sampler2D depthtex1;

const float reflectionDepthAbsoluteTolerance = 0.02;
const float reflectionDepthRelativeTolerance = 0.005;

bool validRoughReflectionPath(vec4 guide, vec4 path) {
    if (veiledReflectionGuideMode(guide) != VEILED_REFLECTION_GUIDE_ROUGH || guide.y < 0.0) return false;
    float kind = path.y;
    bool terrain = kind == float(VEILED_SCENE_HIT_TERRAIN);
    bool emptyKey = all(equal(path.zw, vec2(0.0)));
    if (!veiledReflectionGuideHasHit(guide)) {
        // An absorbed sample retains the default terrain kind.
        return guide.z == 0.0 && emptyKey && (terrain || kind == float(VEILED_REFLECTION_FIRST_HIT_ENVIRONMENT));
    }
    if (guide.z <= 0.0) return false;
    if (kind == float(VEILED_SCENE_HIT_ACTOR)) {
        return !emptyKey && all(greaterThanEqual(path.zw, vec2(0.0)))
            && all(lessThanEqual(path.zw, vec2(65535.0))) && all(equal(path.zw, floor(path.zw)));
    }
    return emptyKey && (terrain || kind == float(VEILED_SCENE_HIT_WATER_INTERFACE));
}

bool validCurrentReflectionGuide(uint flags, vec4 guide, vec4 path) {
    uint mode = veiledReflectionGuideMode(guide);
    bool hasHit = veiledReflectionGuideHasHit(guide);
    if (mode == 0u || !finiteVector(guide) || !finiteVector(path)
            || hasHit != ((flags & VEILED_REFLECTION_HAS_FIRST_HIT) != 0u)) return false;

    bool planar = (flags & VEILED_REFLECTION_PLANAR_VALID) != 0u;
    bool spatial = (flags & VEILED_REFLECTION_SPATIAL_ELIGIBLE) != 0u;
    bool history = (flags & VEILED_REFLECTION_HISTORY_ELIGIBLE) != 0u;
    bool environment = (flags & VEILED_REFLECTION_ENVIRONMENT) != 0u;
    if (mode == VEILED_REFLECTION_GUIDE_PLANAR) return planar && history && !spatial && !environment;
    if (planar || !validRoughReflectionPath(guide, path)) return false;
    if (!hasHit && environment != (path.y == float(VEILED_REFLECTION_FIRST_HIT_ENVIRONMENT))) return false;
    return !history || (!environment && path.y != float(VEILED_SCENE_HIT_ACTOR));
}

bool reflectionPixelInside(ivec2 pixel, ivec2 extent) {
    return all(greaterThanEqual(pixel, ivec2(0))) && all(lessThan(pixel, extent));
}

bool sameReflectionReceiver(vec4 a, vec4 b) {
    uint mode = veiledReflectionGuideMode(a);
    return mode != 0u && mode == veiledReflectionGuideMode(b)
        && veiledReflectionGuideMaterial(a) == veiledReflectionGuideMaterial(b)
        && (mode == VEILED_REFLECTION_GUIDE_PLANAR || abs(a.y - b.y) <= 1e-4);
}

vec3 reflectionViewPoint(ivec2 pixel, ivec2 extent) {
    vec2 uv = (vec2(pixel) + 0.5) / vec2(extent);
    return viewPointAtDepth(uv, texelFetch(depthtex1, pixel, 0).r);
}

bool sameRoughSurface(uint flags, vec4 guide, vec4 path, vec3 point, vec3 normal, ivec2 tap, ivec2 extent,
        out float distance, out float agreement) {
    distance = 0.0;
    agreement = 0.0;
    if (!reflectionPixelInside(tap, extent)) return false;
    vec4 raw = texelFetch(colortex25, tap, 0);
    if (!finiteVector(raw) || !veiledReflectionSpatialEligible(raw.a)) return false;
    uint donorFlags = veiledReflectionSampleFlags(raw.a);
    if (((flags ^ donorFlags) & (VEILED_REFLECTION_ENVIRONMENT | VEILED_REFLECTION_HAS_FIRST_HIT)) != 0u) return false;
    vec4 donorGuide = texelFetch(colortex26, tap, 0);
    vec4 donorPath = texelFetch(colortex27, tap, 0);
    if (!validCurrentReflectionGuide(donorFlags, donorGuide, donorPath)
            || !sameReflectionReceiver(guide, donorGuide) || any(notEqual(path.yzw, donorPath.yzw))) return false;
    float depthTolerance = max(reflectionDepthAbsoluteTolerance,
        reflectionDepthRelativeTolerance * max(guide.z, donorGuide.z));
    if (abs(guide.z - donorGuide.z) > depthTolerance) return false;

    vec3 other = reflectionViewPoint(tap, extent);
    vec4 receiver = texelFetch(colortex9, tap, 0);
    if (!finiteVector(receiver) || receiver.w != staticSurfacePolicy) return false;
    vec3 otherNormal = decodeOctNormal(receiver.xy);
    distance = abs(dot(normal, mat3(gbufferModelViewInverse) * (other - point)));
    agreement = dot(normal, otherNormal);
    return distance <= 0.05 && agreement >= 0.92;
}

#endif
