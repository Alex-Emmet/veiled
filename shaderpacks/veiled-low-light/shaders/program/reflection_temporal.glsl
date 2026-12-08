#include "/lib/reflection/reconstruction.glsl"
#include "/lib/temporal/reprojection.glsl"
#include "/lib/temporal/clip.glsl"
#include "/lib/reflection/history.glsl"

/* RENDERTARGETS: 28,29,30,31 */
layout(location = 0) out vec4 radianceOut;
layout(location = 1) out vec4 momentsOut;
layout(location = 2) out vec4 guideOut;
layout(location = 3) out vec4 pathOut;

uniform sampler2D colortex3;
uniform int veiledReflectionSceneSerial;

bool gatherReflectionHistory(vec2 uv, ivec2 extent, vec4 guide, vec4 path, vec3 normal, float depth, vec2 planar,
        float serial, ReflectionActorJournal journal, out vec4 history, out vec2 moments,
        out ReflectionDependencies dependencies) {
    vec2 at = uv * vec2(extent) - 0.5;
    ivec2 first = ivec2(floor(at));
    vec2 fraction = fract(at);
    float total = 0.0;
    history = vec4(0.0);
    moments = vec2(0.0);
    dependencies = veiledIncompleteDependencies();
    for (int y = 0; y < 2; ++y) {
        for (int x = 0; x < 2; ++x) {
            ivec2 tap = first + ivec2(x, y);
            vec2 weights = mix(1.0 - fraction, fraction, vec2(x, y));
            float weight = weights.x * weights.y;
            if (weight <= 0.0 || !reflectionPixelInside(tap, extent)) continue;
            vec4 oldGuide = texelFetch(colortex30, tap, 0);
            if (!sameReflectionReceiver(guide, oldGuide)) continue;
            vec4 oldPath = texelFetch(colortex31, tap, 0);
            if (!finiteVector(oldGuide) || !finiteVector(oldPath)) continue;
            if (veiledReflectionGuideMode(guide) == VEILED_REFLECTION_GUIDE_PLANAR) {
                float virtualDepth = -(gbufferPreviousModelView * vec4(oldPath.xyz, 1.0)).z;
                float depthTolerance = max(reflectionDepthAbsoluteTolerance, reflectionDepthRelativeTolerance * planar.x);
                if (oldPath.w != path.w || abs(virtualDepth - planar.x) > depthTolerance
                        || abs(oldGuide.z - planar.y) > 0.002) continue;
            } else {
                if (!validRoughReflectionPath(oldGuide, oldPath) || oldPath.y == float(VEILED_SCENE_HIT_ACTOR)
                        || oldPath.y == float(VEILED_REFLECTION_FIRST_HIT_ENVIRONMENT)) continue;
                vec4 receiver = texelFetch(colortex3, tap, 0);
                if (!finiteVector(receiver) || receiver.w != staticSurfacePolicy
                        || abs(receiver.z - depth) > max(0.04, 0.005 * depth)
                        || dot(decodeOctNormal(receiver.xy), normal) < 0.92) continue;
            }
            vec4 data = texelFetch(colortex29, tap, 0);
            vec4 value = texelFetch(colortex28, tap, 0);
            if (!finiteVector(value) || !finiteVector(data) || data.w != serial || value.a < 1.0) continue;
            ReflectionDependencies donor = veiledDecodeDependencies(oldGuide, oldPath, journal);
            if (!veiledActorDependenciesUnchanged(journal, data.z, donor)) continue;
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

vec3 clipReflectionHistory(ivec2 pixel, ivec2 extent, uint flags, vec4 guide, vec4 path, vec3 point, vec3 normal,
        vec3 current, vec3 history, float variance, ReflectionActorJournal journal,
        inout ReflectionDependencies dependencies) {
    vec3 low = current, high = current;
    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            ivec2 tap = pixel + ivec2(x, y);
            float distance, agreement;
            if ((x != 0 || y != 0) && sameRoughSurface(flags, guide, path, point, normal, tap, extent, distance, agreement)) {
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
    if (!veiledReflectionTargetsReady || !taaActiveView()) return;

    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 extent = textureSize(colortex25, 0);
    vec4 raw = texelFetch(colortex25, pixel, 0);
    vec4 guide = texelFetch(colortex26, pixel, 0);
    vec4 path = texelFetch(colortex27, pixel, 0);
    uint flags = veiledReflectionSampleFlags(raw.a);
    if ((flags & veiledReflectionReuseMask) == 0u || !finiteVector(raw)
            || !validCurrentReflectionGuide(flags, guide, path)) return;

    float serial = float(veiledReflectionSceneSerial);
    float value = luminance(raw.rgb);
    radianceOut = vec4(raw.rgb, 1.0);
    momentsOut = vec4(value, value * value, -1.0, serial);
    guideOut = guide;
    pathOut = path;
    if (!veiledReflectionHistoryEligible(raw.a)) return;

    ReflectionActorJournal journal = veiledReflectionActorJournal();
    ReflectionDependencies dependencies = veiledDecodeDependencies(guide, path, journal);
    if (dependencies.complete) momentsOut.z = float(journal.sequence);

    vec2 jitter;
    if (!dependencies.complete || !taaPreviousDescriptor(extent, jitter)) return;

    vec4 receiver = texelFetch(colortex9, pixel, 0);
    if (!finiteVector(receiver) || receiver.w != staticSurfacePolicy) return;
    vec3 point = reflectionViewPoint(pixel, extent);
    vec3 normal = decodeOctNormal(receiver.xy);
    vec2 oldUv;
    float oldDepth;
    vec2 oldPlanar = vec2(0.0);
    bool projected;
    uint mode = veiledReflectionGuideMode(guide);
    if (mode == VEILED_REFLECTION_GUIDE_PLANAR) {
        projected = reprojectPlanarReflection(normal, vec4(path.xyz, guide.z), jitter, oldUv, oldDepth,
            oldPlanar.x, oldPlanar.y);
    } else {
        projected = reprojectStaticSurface(point, jitter, oldUv, oldDepth);
    }

    vec4 history;
    vec2 oldMoments;
    ReflectionDependencies retained;
    if (!projected || !gatherReflectionHistory(oldUv, extent, guide, path, normal, oldDepth, oldPlanar,
            serial, journal, history, oldMoments, retained)) return;
    float variance = max(oldMoments.y - oldMoments.x * oldMoments.x, 0.0);
    float delta = abs(value - oldMoments.x);
    float tolerance = 0.002 + 2.0 * sqrt(variance) + 0.3 * max(value, oldMoments.x);
    float agreement = 1.0 - smoothstep(tolerance, 3.0 * tolerance, delta);
    float age = min(1.0 + history.a * agreement, 12.0);
    if (age <= 1.0) return;
    dependencies = veiledUnionDependencies(dependencies, retained);
    vec3 clipped = mode == VEILED_REFLECTION_GUIDE_ROUGH
        ? clipReflectionHistory(pixel, extent, flags, guide, path, point, normal, raw.rgb, history.rgb, variance,
            journal, dependencies) : history.rgb;
    radianceOut = vec4(mix(clipped, raw.rgb, 1.0 / age), age);
    momentsOut.xy = mix(oldMoments, momentsOut.xy, 1.0 / age);
    veiledEncodeDependencies(dependencies, journal, guideOut, pathOut);
}
