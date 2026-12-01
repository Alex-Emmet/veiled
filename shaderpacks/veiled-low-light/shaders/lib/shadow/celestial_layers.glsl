#ifndef VEILED_CELESTIAL_LAYERS_GLSL
#define VEILED_CELESTIAL_LAYERS_GLSL

#if defined(VEILED_COLORED_CELESTIAL_SHADOWS_ACTIVE)
const int celestialLayerSlots = int(VEILED_CELESTIAL_LAYER_SLOTS);
const uint celestialLayerUnknown = 4096u;
const float celestialDepthRange = 524286.0;

#ifdef VEILED_CELESTIAL_LAYER_CAPTURE
#include "/lib/lpv/material.glsl"

layout(r32ui) uniform coherent uimage3D veiledCelestialLayers;

void captureCelestialLayer(ivec2 pixel, float depth, uint material) {
    uint packedDepth = 1u + uint(round((1.0 - clamp(depth, 0.0, 1.0)) * celestialDepthRange));
    uint payload = celestialLayerUnknown;
    if (materialCelestialThinSheet(material)) {
        uvec3 rgb = uvec3(round(clamp(materialTransmission(material), 0.0, 1.0) * 15.0));
        payload = rgb.r | (rgb.g << 4u) | (rgb.b << 8u);
    }

    // Each slot retains its nearest sample and passes the displaced sample down.
    uint candidate = (packedDepth << 13u) | payload;
    for (int layer = 0; layer < celestialLayerSlots; ++layer) {
        uint previous = imageAtomicMax(veiledCelestialLayers, ivec3(pixel, layer), candidate);
        if (previous == 0u) return;
        candidate = min(previous, candidate);
    }
}
#else
uniform usampler3D veiledCelestialLayersTex;

vec3 celestialLayerTransmission(ivec2 pixel, float receiverDepth, out bool complete) {
    complete = true;
    vec3 transmission = vec3(1.0);
    uint previous = 0u;
    for (int layer = 0; layer < celestialLayerSlots; ++layer) {
        uint record = texelFetch(veiledCelestialLayersTex, ivec3(pixel, layer), 0).r;
        if (record == 0u) break;
        float depth = 1.0 - float((record >> 13u) - 1u) / celestialDepthRange;
        if (depth >= receiverDepth) break;

        if ((record & celestialLayerUnknown) != 0u || layer == celestialLayerSlots - 1) {
            complete = false;
            return vec3(1.0);
        }
        if (record == previous) continue;
        previous = record;
        uvec3 rgb = (uvec3(record) >> uvec3(0u, 4u, 8u)) & 15u;
        transmission *= vec3(rgb) / 15.0;
    }
    return transmission;
}
#endif
#endif

#endif
