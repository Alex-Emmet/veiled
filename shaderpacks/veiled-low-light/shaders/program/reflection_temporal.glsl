#include "/lib/reflection/reconstruction.glsl"
#include "/lib/temporal/reprojection.glsl"
#include "/lib/temporal/clip.glsl"
#include "/lib/reflection/history.glsl"
#include "/lib/reflection/environment_descriptor.glsl"
#ifdef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
#include "/program/local_history/resolve.glsl"
#endif

/* RENDERTARGETS: 28,29,30,31 */
layout(location = 0) out vec4 radianceOut;
layout(location = 1) out vec4 momentsOut;
layout(location = 2) out vec4 guideOut;
layout(location = 3) out vec4 pathOut;

uniform sampler2D colortex3;
uniform int veiledReflectionSceneSerial;

bool gatherReflectionHistory(vec2 uv, ivec2 extent, vec4 guide, vec4 path, vec3 normal, float depth, vec2 planar,
        float serial, ReflectionActorJournal journal, uint translatedActor, ReflectionDependencies current,
        out vec4 history, out vec2 moments,
        out ReflectionDependencies dependencies) {
    vec2 at = uv * vec2(extent) - 0.5;
    ivec2 first = ivec2(floor(at));
    vec2 fraction = fract(at);
    float total = 0.0;
    history = vec4(0.0);
    moments = vec2(0.0);
    dependencies = veiledIncompleteDependencies();
    uint mode = veiledReflectionGuideMode(guide);
    for (int y = 0; y < 2; ++y) {
        for (int x = 0; x < 2; ++x) {
            ivec2 tap = first + ivec2(x, y);
            vec2 weights = mix(1.0 - fraction, fraction, vec2(x, y));
            float weight = weights.x * weights.y;
            if (weight <= 0.0 || !reflectionPixelInside(tap, extent)) continue;
            vec4 value = texelFetch(colortex28, tap, 0);
            if (!finiteVector(value) || value.a < 1.0) continue;

            vec4 oldGuide = texelFetch(colortex30, tap, 0);
            if (!sameReflectionReceiver(guide, oldGuide)) continue;
            vec4 oldPath = texelFetch(colortex31, tap, 0);
            if (!finiteVector(oldGuide) || !finiteVector(oldPath)) continue;
            if (mode == VEILED_REFLECTION_GUIDE_PLANAR) {
                float virtualDepth = -(gbufferPreviousModelView * vec4(oldPath.xyz, 1.0)).z;
                if (oldPath.w != path.w || abs(virtualDepth - planar.x) > max(0.02, 0.005 * planar.x)
                        || abs(oldGuide.z - planar.y) > 0.002) continue;
            } else if (mode == VEILED_REFLECTION_GUIDE_ENVIRONMENT) {
                if (!sameEnvironmentPath(guide, path, oldGuide, oldPath)) continue;
            } else {
                if (!sameRoughPath(guide, path, oldGuide, oldPath)) continue;
            }
            if (translatedActor != 0u || mode != VEILED_REFLECTION_GUIDE_PLANAR) {
                vec4 receiver = texelFetch(colortex3, tap, 0);
                if (!finiteVector(receiver) || receiver.w != staticSurfacePolicy
                        || abs(receiver.z - depth) > max(0.04, 0.005 * depth)
                        || dot(decodeOctNormal(receiver.xy), normal) < 0.92) continue;
            }
            vec4 data = texelFetch(colortex29, tap, 0);
            if (!finiteVector(data) || data.w != serial) continue;
            ReflectionDependencies donor = veiledDecodeDependencies(oldGuide, oldPath, journal);
            ReflectionDependencies visibility = translatedActor == 0u ? donor : veiledUnionDependencies(current, donor);
            if (mode == VEILED_REFLECTION_GUIDE_ENVIRONMENT) {
                if (!donor.complete || !journal.complete || data.z != float(journal.sequence)) continue;
            } else if (!veiledActorDependenciesUnchanged(journal, data.z, visibility, translatedActor)) {
                continue;
            }
            dependencies = total == 0.0 ? donor : veiledUnionDependencies(dependencies, donor);
            history += value * weight;
            moments += data.xy * weight;
            total += weight;
        }
    }
    if (total <= 0.0) return false;
    history.rgb /= total;
    history.a = 1.0 + (history.a / total - 1.0) * total;
    moments /= total;
    return true;
}

vec3 clipReflectionHistory(ivec2 pixel, ivec2 extent, vec4 guide, vec4 path, vec3 point, vec3 normal,
        vec3 current, vec3 history, float variance, ReflectionActorJournal journal,
        inout ReflectionDependencies dependencies) {
    vec3 low = current, high = current;
    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            ivec2 tap = pixel + ivec2(x, y);
            float distance, agreement;
            if ((x != 0 || y != 0) && sameRoughSurface(guide, path, point, normal, tap, extent, distance, agreement)) {
                ReflectionDependencies donor = veiledDecodeDependencies(texelFetch(colortex26, tap, 0),
                    texelFetch(colortex27, tap, 0), journal);
                if (!donor.complete) continue;
                dependencies = veiledUnionDependencies(dependencies, donor);
                vec3 value = texelFetch(colortex25, tap, 0).rgb;
                low = min(low, value);
                high = max(high, value);
            }
        }
    }
    float expansion = 2.0 * sqrt(max(variance, 0.0));
    return clipHistory(history, max(low - expansion, vec3(0.0)), high + expansion);
}

void main() {
    radianceOut = momentsOut = guideOut = pathOut = vec4(0.0);
    ivec2 pixel = ivec2(gl_FragCoord.xy);
#ifdef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
    if (veiledLocalReceiverTag(-texelFetch(colortex26, pixel, 0).x)) {
        veiledResolveLocalHistory(radianceOut, momentsOut, guideOut, pathOut);
        return;
    }
#endif
    if (!veiledOpticalHistoryTargetsReady || !taaActiveView()) return;

    ivec2 extent = textureSize(colortex25, 0);
    vec4 raw = texelFetch(colortex25, pixel, 0);
    vec4 guide = texelFetch(colortex26, pixel, 0);
    vec4 path = texelFetch(colortex27, pixel, 0);
    uint mode = veiledReflectionGuideMode(guide);
    bool temporalEligible = veiledReflectionHistoryEligible(raw.a);
    if ((!temporalEligible && !veiledReflectionSpatialEligible(raw.a)) || !finiteVector(raw) || !finiteVector(guide)
            || !finiteVector(path) || mode == 0u) return;

    ReflectionActorJournal journal = veiledReflectionActorJournal();
    ReflectionDependencies dependencies = veiledDecodeDependencies(guide, path, journal);
    float serial = float(veiledReflectionSceneSerial);
    float sequence = dependencies.complete ? float(journal.sequence) : -1.0;
    float value = luminance(raw.rgb);
    radianceOut = vec4(raw.rgb, 1.0);
    momentsOut = vec4(value, value * value, sequence, serial);
    guideOut = guide;
    pathOut = path;

    vec2 jitter;
    if (!temporalEligible || !dependencies.complete || !taaPreviousDescriptor(extent, jitter)) return;
    if (mode == VEILED_REFLECTION_GUIDE_ENVIRONMENT && !veiledPreviousEnvironmentMatches()) return;

    vec4 receiver = texelFetch(colortex9, pixel, 0);
    if (!finiteVector(receiver) || receiver.w != staticSurfacePolicy) return;
    vec3 point = reflectionViewPoint(pixel, extent);
    vec3 normal = decodeOctNormal(receiver.xy);
    vec2 oldUv;
    float oldDepth;
    vec2 oldPlanar = vec2(0.0);
    bool projected;
    uint translatedActor = 0u;
    vec4 previousPath = path;
    if (mode == VEILED_REFLECTION_GUIDE_PLANAR) {
        if (veiledReflectionGuideActorTranslation(guide)) {
            if ((veiledReflectionGuideBits(guide) & VEILED_REFLECTION_GUIDE_ACTOR_PREVIOUS_VISIBLE) == 0u
                    || path.w < 1.0 || path.w != floor(path.w)
                    || path.w > float(VEILED_SCENE_ACTOR_PARTS * VEILED_REFLECTION_ACTOR_PRIMITIVE_STRIDE)) return;
            uint key = uint(path.w);
            int part = int(veiledReflectionActorPart(key)) - 1;
            int column = int(VEILED_SCENE_ACTOR_PART_COLUMN);
            translatedActor = veiledActorTexel(column + int(VEILED_SCENE_ACTOR_PART_APPEARANCE_TEXEL), part).w;
            uvec4 motion = veiledActorTexel(column + int(VEILED_SCENE_ACTOR_PART_TRANSLATION_TEXEL), part);
            if (translatedActor == 0u || motion.w == 0u || motion.w > VEILED_SCENE_ACTOR_PARTS) return;
            previousPath.xyz += reflect(uintBitsToFloat(motion.xyz), normal);
            previousPath.w = float(veiledReflectionActorPath(motion.w, veiledReflectionActorPrimitive(key)));
        }
        projected = reprojectPlanarReflection(normal, vec4(previousPath.xyz, guide.z), jitter, oldUv, oldDepth,
            oldPlanar.x, oldPlanar.y);
    } else {
        projected = reprojectStaticSurface(point, jitter, oldUv, oldDepth);
    }

    vec4 history;
    vec2 oldMoments;
    ReflectionDependencies retained;
    if (!projected || !gatherReflectionHistory(oldUv, extent, guide, previousPath, normal, oldDepth, oldPlanar,
            serial, journal, translatedActor, dependencies, history, oldMoments, retained)) return;
    float variance = max(oldMoments.y - oldMoments.x * oldMoments.x, 0.0);
    float delta = abs(value - oldMoments.x);
    float tolerance = 0.002 + 2.0 * sqrt(variance) + 0.3 * max(value, oldMoments.x);
    float agreement = 1.0 - smoothstep(tolerance, 3.0 * tolerance, delta);
    float age = min(1.0 + history.a * agreement, 12.0);
    if (age <= 1.0) return;
    dependencies = veiledUnionDependencies(dependencies, retained);
    vec3 clipped = mode == VEILED_REFLECTION_GUIDE_ROUGH
        ? clipReflectionHistory(pixel, extent, guide, path, point, normal, raw.rgb, history.rgb, variance,
            journal, dependencies) : history.rgb;
    radianceOut = vec4(mix(clipped, raw.rgb, 1.0 / age), age);
    momentsOut.xy = mix(oldMoments, momentsOut.xy, 1.0 / age);
    veiledEncodeDependencies(dependencies, journal, guideOut, pathOut);
}
