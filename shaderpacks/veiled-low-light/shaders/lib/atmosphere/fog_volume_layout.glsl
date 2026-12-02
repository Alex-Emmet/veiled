#ifndef VEILED_FOG_VOLUME_LAYOUT_GLSL
#define VEILED_FOG_VOLUME_LAYOUT_GLSL

#include "/lib/atmosphere/generated_fog_layout.glsl"
#include "/lib/atmosphere/endpoint.glsl"
#include "/lib/pipeline/host.glsl"

uniform bool veiledFogVolumeTargetsReady;

#ifndef VEILED_FRAME_COUNTER
#define VEILED_FRAME_COUNTER
uniform int frameCounter;
#endif

ivec2 fogPrefixPixel(ivec2 column, int slice) {
    ivec2 tile = ivec2(slice % fogVolumeTilesPerRow, slice / fogVolumeTilesPerRow);
    return tile * fogVolumeColumns + column;
}

ivec2 fogVolumeDescriptor(int index) {
    return ivec2(index, fogVolumeExtent.y - 1);
}

vec4 fogVolumeFrameStamp() {
    uint frame = uint(frameCounter);
    return vec4(float(frame & 0xffffu), float(frame >> 16u), veiledRenderEpoch);
}

float fogVolumeLogLimit() {
    return log2(1.0 + max(far, cloudTraceLimit));
}

float fogSliceDistance(int slice, float logLimit) {
    return exp2(float(slice) / float(fogVolumeSlices - 1) * logLimit) - 1.0;
}

bool fogVolumeAvailable() {
    return veiledHostCompatible() && veiledInteractiveView && veiledFogVolumeTargetsReady
        && any(notEqual(veiledRenderEpoch, vec2(0.0))) && isEyeInWater == 0;
}

#endif
