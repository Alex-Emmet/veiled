#ifndef VEILED_SCENE_TERRAIN_GLSL
#define VEILED_SCENE_TERRAIN_GLSL

#include "/lib/scene/block_atlas.glsl"
#include "/lib/scene/cube_faces.glsl"

bool veiledTerrainTriangle(vec3 origin, vec3 direction, vec3 a, vec3 b, vec3 c,
        out float distance, out vec3 barycentric, out vec3 normal) {
    vec3 ab = b - a;
    vec3 ac = c - a;
    vec3 p = cross(direction, ac);
    float determinant = dot(ab, p);
    if (determinant <= 0.0) return false;

    vec3 fromA = origin - a;
    vec3 q = cross(fromA, ab);
    float u = dot(fromA, p) / determinant;
    float v = dot(direction, q) / determinant;
    if (u < 0.0 || v < 0.0 || u + v > 1.0) return false;

    distance = dot(ac, q) / determinant;
    barycentric = vec3(1.0 - u - v, u, v);
    normal = normalize(cross(ab, ac));
    return true;
}

int veiledIntersectTerrain(uint data, vec3 origin, vec3 direction, float minDistance, float maxDistance,
        int entryAxis, float footprint, float spread, inout int workBudget,
        out float distance, out vec3 normal, out vec2 uv) {
    distance = maxDistance;
    normal = vec3(0.0);
    uv = vec2(0.0);
    int model = int((data >> VEILED_SCENE_CUBE_SHIFT) & VEILED_SCENE_CUBE_MASK);
    if (model == 0 || model > int(VEILED_SCENE_CUBE_CAPACITY)) return -1;

    uint enabledFaces = data >> VEILED_SCENE_TERRAIN_CULL_SHIFT;
    ivec2 header = ivec2(int(VEILED_SCENE_TERRAIN_HEADER), model - 1);
    uint quadCount = texelFetch(veiledSceneCubeFacesTex, header, 0).r;
    if (quadCount == 0u) {
        if (entryAxis < 0) return -1;
        int face = (entryAxis == 0 ? 4 : entryAxis == 1 ? 0 : 2) + int(direction[entryAxis] < 0.0);
        if ((enabledFaces & (1u << face)) == 0u) return 0;

        vec3 point = clamp(origin + direction * minDistance, 0.0, 1.0);
        vec2 tangents = entryAxis == 0 ? point.yz : entryAxis == 1 ? point.xz : point.xy;
        distance = minDistance;
        normal[entryAxis] = -sign(direction[entryAxis]);
        uv = veiledSceneTexcoord(face, model, tangents);
        return 1;
    }
    if (quadCount > VEILED_SCENE_TERRAIN_MAX_QUADS) return -1;

    int status = 0;
    for (int i = 0; i < int(quadCount); ++i) {
        if (workBudget <= 0) return -1;
        workBudget--;
        ivec2 base = header + ivec2(1 + i * int(VEILED_SCENE_TERRAIN_QUAD_TEXELS), 0);
        uvec4 first = texelFetch(veiledSceneCubeFacesTex, base, 0);
        uint face = first.w & 7u;
        if (face < VEILED_SCENE_CUBE_FACES && (enabledFaces & (1u << face)) == 0u) continue;

        vec3 positions[4];
        positions[0] = uintBitsToFloat(first.xyz);
        for (int vertex = 1; vertex < 4; ++vertex)
            positions[vertex] = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, base + ivec2(2 * vertex, 0), 0).xyz);

        for (int triangle = 0; triangle < 2; ++triangle) {
            int b = triangle + 1;
            int c = triangle + 2;
            float candidate;
            vec3 weights;
            vec3 candidateNormal;
            if (!veiledTerrainTriangle(origin, direction, positions[0], positions[b], positions[c],
                    candidate, weights, candidateNormal)) continue;
            const float edgeTolerance = 1e-5;
            if (candidate < minDistance - edgeTolerance || candidate > distance + edgeTolerance) continue;
            if (status != 0 && candidate >= distance) continue;

            vec2 uv0 = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, base + ivec2(1, 0), 0).xy);
            vec2 uv1 = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, base + ivec2(2 * b + 1, 0), 0).xy);
            vec2 uv2 = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, base + ivec2(2 * c + 1, 0), 0).xy);
            vec2 candidateUv = mat3x2(uv0, uv1, uv2) * weights;
            if ((first.w & VEILED_SCENE_TERRAIN_CUTOUT) != 0u) {
                if (workBudget <= 0) return -1;
                workBudget--;
                float lod = log2(max(footprint + candidate * spread, 1.0));
                if (textureLod(veiledBlockAtlas, candidateUv, lod).a < 0.5) continue;
            }

            status = 1;
            distance = clamp(candidate, minDistance, maxDistance);
            normal = candidateNormal;
            uv = candidateUv;
        }
    }
    return status;
}

#endif
