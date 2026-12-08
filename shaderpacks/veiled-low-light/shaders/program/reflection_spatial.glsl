#include "/lib/reflection/reconstruction.glsl"

/* RENDERTARGETS: 28,30,31 */
layout(location = 0) out vec4 radianceOut;
layout(location = 1) out vec4 guideOut;
layout(location = 2) out vec4 pathOut;

void main() {
    radianceOut = guideOut = pathOut = vec4(0.0);
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 center = texelFetch(colortex28, pixel, 0);
#ifdef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
    if (finiteVector(center) && center.a < 0.0) {
        radianceOut = center;
        guideOut = texelFetch(colortex30, pixel, 0);
        pathOut = texelFetch(colortex31, pixel, 0);
        return;
    }
#endif
    if (!veiledOpticalHistoryTargetsReady) return;
    ivec2 extent = textureSize(colortex25, 0);
    radianceOut = center;
    vec4 guide = texelFetch(colortex30, pixel, 0);
    guideOut = guide;
    pathOut = texelFetch(colortex31, pixel, 0);
    if (!veiledReflectionSpatialEligible(texelFetch(colortex25, pixel, 0).a)
            || !finiteVector(center) || center.a < 1.0
            || veiledReflectionGuideMode(guide) != VEILED_REFLECTION_GUIDE_ROUGH) return;

    vec3 point = reflectionViewPoint(pixel, extent);
    vec4 receiver = texelFetch(colortex9, pixel, 0);
    if (!finiteVector(receiver) || receiver.w != staticSurfacePolicy) return;
    vec3 normal = decodeOctNormal(receiver.xy);
    vec4 moments = texelFetch(colortex29, pixel, 0);
    ReflectionActorJournal journal = veiledReflectionActorJournal();
    ReflectionDependencies dependencies = veiledDecodeDependencies(guide, pathOut, journal);
    float variance = max(moments.y - moments.x * moments.x, 0.0);
    float centerLuminance = luminance(center.rgb);
    float sigma = max(3.0 * sqrt(variance), 0.005 + 0.25 * centerLuminance);
    vec3 color = center.rgb;
    float weights = 1.0;
    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            if (x == 0 && y == 0) continue;
            ivec2 tap = pixel + REFLECTION_STEP * ivec2(x, y);
            float distance, agreement;
            if (!sameRoughSurface(guide, pathOut, point, normal, tap, extent, distance, agreement)) continue;

            vec4 value = texelFetch(colortex28, tap, 0);
            if (value.a < 1.0 || !finiteVector(value)) continue;
            float tent = (x == 0 || y == 0) ? 0.5 : 0.25;
            float delta = abs(luminance(value.rgb) - centerLuminance);
            float weight = tent * exp(-distance / 0.02 - (1.0 - agreement) / 0.05 - delta / sigma);
            if (weight <= 0.0) continue;
            color += weight * value.rgb;
            weights += weight;
            if (dependencies.complete) {
                vec2 stamp = texelFetch(colortex29, tap, 0).zw;
                ReflectionDependencies donor = veiledDecodeDependencies(texelFetch(colortex30, tap, 0),
                    texelFetch(colortex31, tap, 0), journal);
                donor.complete = donor.complete && all(equal(stamp, moments.zw));
                dependencies = veiledUnionDependencies(dependencies, donor);
            }
        }
    }
    radianceOut = vec4(color / weights, center.a);
    veiledEncodeDependencies(dependencies, journal, guideOut, pathOut);
}
