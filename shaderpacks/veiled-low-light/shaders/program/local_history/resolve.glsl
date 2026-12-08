#define VEILED_READ_LOCAL_HISTORY
#include "/lib/lighting/local_history.glsl"
#include "/lib/color.glsl"

vec3 veiledClipLocalHistory(vec3 previous, vec3 current, vec2 moments) {
    float luminanceNow = luminance(current);
    float luminanceBefore = luminance(previous);
    float sigma = sqrt(max(moments.y - moments.x * moments.x, 0.0));
    float radius = max(3.0 * sigma, 0.25 * max(luminanceNow, luminanceBefore) + 0.002);
    if (luminanceBefore <= 0.0) return previous;
    float clipped = clamp(luminanceBefore, max(0.0, luminanceNow - radius), luminanceNow + radius);
    return previous * (clipped / luminanceBefore);
}

void veiledResolveLocalHistory(out vec4 estimateOut, out vec4 momentsOut, out vec4 geometryOut, out vec4 shadingOut) {
    estimateOut = vec4(0.0);
    momentsOut = vec4(0.0);
    geometryOut = vec4(0.0);
    shadingOut = vec4(0.0);
    if (!veiledLocalHistoryView()) return;

    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 extent = textureSize(colortex26, 0);
    vec4 raw = texelFetch(colortex27, pixel, 0);
    if ((uint(raw.a) & localHistoryTrusted) == 0u) return;
    OpaqueLocalReceiver receiver;
    if (!veiledLoadLocalReceiver(pixel, extent, receiver)) return;

    ReflectionActorJournal journal = veiledLocalActorJournal();
    ReflectionDependencies region = veiledLocalDependencyRegion(receiver);
    OpaqueLocalHistory previous;
    bool reuse = veiledPreviousLocalHistory(receiver, extent, journal, region, previous);
    if (reuse) region = previous.dependencies;
    vec2 packedCells;
    if (!journal.complete || !veiledEncodeLocalRegion(region, veiledLocalDependencyOrigin(), packedCells)) return;

    float value = luminance(raw.rgb);
    float age = 1.0;
    vec3 resolved = raw.rgb;
    vec2 moments = vec2(value, value * value);
    if (reuse) {
        age = min(previous.estimate.a + 1.0, float(VEILED_LOCAL_HISTORY_MAX_AGE));
        resolved = mix(veiledClipLocalHistory(previous.estimate.rgb, raw.rgb, previous.moments), raw.rgb, 1.0 / age);
        moments = mix(previous.moments, moments, 1.0 / age);
    }
    estimateOut = vec4(resolved, veiledLocalHistoryAge(age));
    momentsOut = vec4(moments, veiledLocalAppearance(receiver.albedoAo), float(journal.sequence));
    geometryOut = vec4(encodeOctNormal(receiver.geometricNormal), -receiver.positionView.z, packedCells.x);
    shadingOut = vec4(encodeOctNormal(receiver.shadingNormal), receiver.material, packedCells.y);
}

#ifndef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
/* RENDERTARGETS: 28,29,30,31 */
layout(location = 0) out vec4 estimateOut;
layout(location = 1) out vec4 momentsOut;
layout(location = 2) out vec4 geometryOut;
layout(location = 3) out vec4 shadingOut;

void main() {
    veiledResolveLocalHistory(estimateOut, momentsOut, geometryOut, shadingOut);
}
#endif
