#ifndef VEILED_WATER_COVERAGE_GLSL
#define VEILED_WATER_COVERAGE_GLSL

#include "/lib/pipeline/depth.glsl"
#include "/lib/pipeline/host.glsl"

#ifndef VEILED_FRAME_COUNTER
#define VEILED_FRAME_COUNTER
uniform int frameCounter;
#endif

uniform int veiledWaterLayerClear;
uniform int veiledWaterTextCount;
uniform ivec4 veiledWaterTextDescriptor;
uniform vec2 veiledWaterTextRevision;
uniform mat4 veiledWaterTextProjection;
uniform mat4 veiledWaterTextModelView;
uniform mat4 gbufferModelView;
uniform vec4 veiledWaterTextBounds[VEILED_WATER_TEXT_RECTS];

const float waterRasterFootprint = 2.0;

bool waterLayersMatch(ivec2 extent) {
    if (veiledWaterLayerClear != 0) return true;
    return veiledWaterTextCount > 0 && veiledWaterTextCount <= int(VEILED_WATER_TEXT_RECTS)
        && veiledInteractiveView && all(equal(veiledWaterTextRevision, veiledRenderEpoch))
        && all(equal(veiledWaterTextDescriptor.xyz, ivec3(frameCounter, extent)))
        && veiledWaterTextProjection == gbufferProjection && veiledWaterTextModelView == gbufferModelView
        && all(lessThanEqual(abs(taaCurrentJitterUv()) * vec2(extent), vec2(0.5)));
}

bool waterTextIntersects(vec2 start, vec2 end, vec4 bounds) {
    vec2 delta = end - start;
    bvec2 stationary = lessThan(abs(delta), vec2(1e-8));
    if ((stationary.x && (start.x < bounds.x || start.x > bounds.z))
            || (stationary.y && (start.y < bounds.y || start.y > bounds.w))) return false;
    vec2 denominator = mix(delta, vec2(1.0), stationary);
    vec2 a = (bounds.xy - start) / denominator;
    vec2 b = (bounds.zw - start) / denominator;
    vec2 entry = mix(min(a, b), vec2(0.0), stationary);
    vec2 exit = mix(max(a, b), vec2(1.0), stationary);
    return max(0.0, max(entry.x, entry.y)) <= min(1.0, min(exit.x, exit.y));
}

bool waterForwardClear(vec2 start, vec2 end, ivec2 extent) {
    if (veiledWaterLayerClear != 0) return true;
    // Include the jitter, raster footprint, and the texel center used by the depth/radiance query.
    vec2 padding = waterRasterFootprint / vec2(extent) + 1e-5;
    for (int index = 0; index < veiledWaterTextCount; index++) {
        vec4 bounds = veiledWaterTextBounds[index];
        if (waterTextIntersects(start, end, bounds + vec4(-padding, padding))) return false;
    }
    return true;
}

#endif
