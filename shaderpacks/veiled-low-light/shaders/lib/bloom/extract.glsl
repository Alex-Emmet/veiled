#include "/lib/bloom/response.glsl"
#include "/lib/temporal/jitter.glsl"

vec4 extractBloomFootprint(sampler2D source, ivec2 extent, ivec2 targetExtent) {
    vec2 footprint = vec2(extent) / vec2(targetExtent);
    vec2 lo = (gl_FragCoord.xy - 0.5) * footprint;
    vec2 hi = min(lo + footprint, vec2(extent));
    ivec2 first = clamp(ivec2(floor(lo)), ivec2(0), extent - 1);
    ivec2 end = min(ivec2(ceil(hi)), extent);
    vec2 aspect = vec2(float(extent.x) / float(extent.y), 1.0);
    vec2 gazeCenter = vec2(0.5) + taaCurrentJitterUv();

    vec4 result = vec4(0.0);
    for (int y = first.y; y < end.y; ++y) {
        for (int x = first.x; x < end.x; ++x) {
            ivec2 pixel = ivec2(x, y);
            vec2 overlap = max(min(hi, vec2(pixel + 1)) - max(lo, vec2(pixel)), vec2(0.0));
            vec2 at = (vec2(pixel) + 0.5) / vec2(extent);
            float gaze = 1.0 - smoothstep(0.035, 0.24, length((at - gazeCenter) * aspect));
            vec4 scene = texelFetch(source, pixel, 0);
            result += overlap.x * overlap.y * extractBloomResponse(scene.rgb, scene.a, gaze);
        }
    }

    // Divide by the covered area so each destination texel is an average of source responses.
    return result / ((hi.x - lo.x) * (hi.y - lo.y));
}
