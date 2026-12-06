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

bool reflectionPixelInside(ivec2 pixel, ivec2 extent) {
    return all(greaterThanEqual(pixel, ivec2(0))) && all(lessThan(pixel, extent));
}

bool sameReflectionReceiver(vec4 a, vec4 b) {
    uint mode = veiledReflectionGuideMode(a);
    return mode != 0u && mode == veiledReflectionGuideMode(b)
        && veiledReflectionGuideMaterial(a) == veiledReflectionGuideMaterial(b)
        && veiledReflectionGuideActorTranslation(a) == veiledReflectionGuideActorTranslation(b)
        && (mode == VEILED_REFLECTION_GUIDE_PLANAR || abs(a.y - b.y) <= 1e-4);
}

bool sameRoughPath(vec4 guide, vec4 path, vec4 otherGuide, vec4 otherPath) {
    return path.y > 0.0 && path.y == otherPath.y
        && abs(guide.z - otherGuide.z) <= max(0.05, 0.02 * guide.z);
}

vec3 reflectionViewPoint(ivec2 pixel, ivec2 extent) {
    vec2 uv = (vec2(pixel) + 0.5) / vec2(extent);
    return viewPointAtDepth(uv, texelFetch(depthtex1, pixel, 0).r);
}

bool sameRoughSurface(vec4 guide, vec4 path, vec3 point, vec3 normal, ivec2 tap, ivec2 extent, out float distance,
        out float agreement) {
    distance = 0.0;
    agreement = 0.0;
    if (!reflectionPixelInside(tap, extent)) return false;
    vec4 raw = texelFetch(colortex25, tap, 0);
    vec4 otherGuide = texelFetch(colortex26, tap, 0);
    if (!finiteVector(raw) || !veiledReflectionSpatialEligible(raw.a) || !sameReflectionReceiver(guide, otherGuide)
            || !sameRoughPath(guide, path, otherGuide, texelFetch(colortex27, tap, 0))) return false;
    vec3 other = reflectionViewPoint(tap, extent);
    vec4 receiver = texelFetch(colortex9, tap, 0);
    if (!finiteVector(receiver) || receiver.w != staticSurfacePolicy) return false;
    vec3 otherNormal = decodeOctNormal(receiver.xy);
    distance = abs(dot(normal, mat3(gbufferModelViewInverse) * (other - point)));
    agreement = dot(normal, otherNormal);
    return distance <= 0.05 && agreement >= 0.92;
}

#endif
