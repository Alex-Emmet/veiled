#ifndef VEILED_LPV_SAMPLE_GLSL
#define VEILED_LPV_SAMPLE_GLSL

#include "/lib/lpv/resources.glsl"
#include "/lib/lpv/coordinates.glsl"
#include "/lib/lpv/current_material.glsl"
#include "/lib/shadow/coverage.glsl"

vec4 sampledLpvLight(ivec3 cell) {
    return lpvWriteA() ? texelFetch(veiledLightATex, cell, 0)
        : texelFetch(veiledLightBTex, cell, 0);
}

uvec4 sampledLpvState(int texel) {
    ivec2 pixel = ivec2(texel, 0);
    return lpvWriteA() ? texelFetch(veiledLpvStateATex, pixel, 0)
        : texelFetch(veiledLpvStateBTex, pixel, 0);
}

ivec3 lpvCornerOffset(int corner) {
    return ivec3(corner & 1, (corner >> 1) & 1, (corner >> 2) & 1);
}

void lpvCornerVisibility(uint words[8], int origin, vec3 fraction, bool allowOpaqueEmission, out float visibility[8]) {
    float support[8];
    float reached[8];
    int visited = 0;
    for (int i = 0; i < 8; ++i) {
        vec3 weights = mix(1.0 - fraction, fraction, vec3(lpvCornerOffset(i)));
        vec3 layer = min(2.0 * weights, 1.0);
        support[i] = layer.x * layer.y * layer.z;
        reached[i] = 0.0;
        visibility[i] = 0.0;
    }
    reached[origin] = support[origin];
    visibility[origin] = support[origin];

    // The weakest layer on a route limits its contribution as the stencil shifts.
    for (int step = 0; step < 8; ++step) {
        int corner = 0;
        float strength = 0.0;
        for (int i = 0; i < 8; ++i) {
            if ((visited & (1 << i)) == 0 && reached[i] > strength) {
                corner = i;
                strength = reached[i];
            }
        }
        if (strength <= 0.0) break;

        visited |= 1 << corner;
        for (int axis = 0; axis < 3; ++axis) {
            int side = 1 << axis;
            int donor = corner ^ side;
            int face = 2 * axis + ((corner & side) == 0 ? 0 : 1);
            if (!materialFaceOpen(words[corner], face)) continue;

            float route = min(strength, support[donor]);
            uint material = words[donor];
            if (materialFaceOpen(material, face ^ 1)) {
                reached[donor] = max(reached[donor], route);
                visibility[donor] = max(visibility[donor], route);
            } else if (allowOpaqueEmission && materialEmissionLevel(material) != 0u) {
                visibility[donor] = max(visibility[donor], route);
            }
        }
    }

    // An unobstructed route preserves the original trilinear weight.
    for (int i = 0; i < 8; ++i) {
        float unobstructed = min(support[origin], support[i]);
        visibility[i] = unobstructed > 0.0 ? visibility[i] / unobstructed : 0.0;
    }
}

vec3 colourOnlyBlockLight(vec3 vanilla, vec4 totalVolume) {
    float intensity = luminance(totalVolume.rgb);
    if (intensity <= 1e-5) return vanilla;

    vec3 tint = totalVolume.rgb / intensity;
    float weight = totalVolume.a * smoothstep(1e-5, 0.005, intensity);
    return mix(vanilla, tint * luminance(vanilla), weight);
}

vec4 sampleLightVolume(vec3 playerPosition) {
    vec3 query = lpvPosition(playerPosition);
    vec3 margin = min(query, vec3(lpvSize) - query);
    float edge = min(min(margin.x, margin.y), margin.z);
    float radius = min(float(LPV_SIZE) * 0.8660254, max(0.0, shadowCasterDistance() - 6.0));
    if (radius <= 0.0) return vec4(0.0);

    float coverage = smoothstep(1.0, 5.0, edge)
        * (1.0 - smoothstep(max(0.0, radius - 5.0), max(0.01, radius), length(playerPosition)));
    if (coverage <= 0.0 || !lpvMatches(sampledLpvState(0), sampledLpvState(1), frameCounter)) return vec4(0.0);

    vec3 coordinate = query - 0.5;
    ivec3 first = ivec3(floor(coordinate));
    ivec3 receiver = ivec3(floor(query)) - first;
    int origin = receiver.x + 2 * receiver.y + 4 * receiver.z;

    uint words[8];
    words[origin] = sampledMaterial(first + receiver);
    if (materialFaces(words[origin]) == 63u) return vec4(0.0);
    uint closedFaces = 0u;
    for (int i = 0; i < 8; ++i) {
        if (i != origin) words[i] = sampledMaterial(first + lpvCornerOffset(i));
        closedFaces |= materialFaces(words[i]);
    }

    vec3 fraction = fract(coordinate);
    float visibility[8];
    if (closedFaces != 0u) lpvCornerVisibility(words, origin, fraction, true, visibility);
    vec4 sum = vec4(0.0);
    float weights = 0.0;
    for (int i = 0; i < 8; ++i) {
        ivec3 corner = lpvCornerOffset(i);
        vec3 trilinear = mix(1.0 - fraction, fraction, vec3(corner));
        float weight = trilinear.x * trilinear.y * trilinear.z;
        if (closedFaces != 0u) weight *= visibility[i];
        if (weight <= 0.0) continue;

        sum += sampledLpvLight(first + corner) * weight;
        weights += weight;
    }

    if (weights <= 0.0) return vec4(0.0);
    vec4 light = sum / weights;
    return vec4(light.rgb, coverage * smoothstep(0.0, lpvTintFadeSeconds, light.a));
}

#endif
