#ifndef VEILED_SCENE_TERRAIN_GLSL
#define VEILED_SCENE_TERRAIN_GLSL

#include "/lib/scene/block_atlas.glsl"
#include "/lib/scene/cube_faces.glsl"

#include "/lib/scene/triangle.glsl"
#include "/lib/scene/cell_event.glsl"
#include "/lib/optics/coverage.glsl"
#include "/lib/optics/tangent_frame.glsl"

bool veiledTerrainTranslucentCube(uint data) {
    uint model = (data >> VEILED_SCENE_CUBE_SHIFT) & VEILED_SCENE_CUBE_MASK;
    if (model == 0u || model > VEILED_SCENE_CUBE_CAPACITY) return false;
    uvec3 record = texelFetch(veiledSceneCubeFacesTex, ivec2(int(VEILED_SCENE_TERRAIN_HEADER), int(model) - 1), 0).rgb;
    return record.b == ((data >> VEILED_SCENE_CUBE_GENERATION_SHIFT) & VEILED_SCENE_CUBE_GENERATION_MASK)
        && (record.g & VEILED_SCENE_TERRAIN_TRANSLUCENT_CUBE) != 0u;
}

vec4 veiledTerrainSpriteBounds(ivec2 quad) {
    return uintBitsToFloat(uvec4(
        texelFetch(veiledSceneCubeFacesTex, quad + ivec2(int(VEILED_SCENE_TERRAIN_QUAD_SPRITE_MIN), 0), 0).zw,
        texelFetch(veiledSceneCubeFacesTex, quad + ivec2(int(VEILED_SCENE_TERRAIN_QUAD_SPRITE_MAX), 0), 0).zw));
}

int veiledIntersectTerrain(uint data, vec3 origin, vec3 direction, float minDistance, float maxDistance,
        int entryAxes, float footprint, float spread, bool shadingFrame, bool anyHit, inout int workBudget,
        out float distance, out vec3 normal, out vec4 tangentFrame, out vec2 uv, out vec4 spriteBounds, out bool tinted) {
    distance = maxDistance;
    normal = vec3(0.0);
    tangentFrame = vec4(0.0);
    uv = vec2(0.0);
    spriteBounds = vec4(0.0);
    tinted = false;
    int model = int((data >> VEILED_SCENE_CUBE_SHIFT) & VEILED_SCENE_CUBE_MASK);
    if (model == 0 || model > int(VEILED_SCENE_CUBE_CAPACITY)) return -1;

    uint enabledFaces = (data >> VEILED_SCENE_TERRAIN_CULL_SHIFT) & 63u;
    ivec2 header = ivec2(int(VEILED_SCENE_TERRAIN_HEADER), model - 1);
    uvec3 record = texelFetch(veiledSceneCubeFacesTex, header, 0).rgb;
    if (record.b != ((data >> VEILED_SCENE_CUBE_GENERATION_SHIFT) & VEILED_SCENE_CUBE_GENERATION_MASK)
            || (record.g & VEILED_SCENE_TERRAIN_TRANSLUCENT_CUBE) != 0u) return -1;
    uint quadCount = record.r;
    if (quadCount == 0u) {
        if (entryAxes == 0) return -1;
        for (int axis = 0; axis < 3; ++axis) {
            if ((entryAxes & (1 << axis)) == 0) continue;
            int face = (axis == 0 ? 4 : axis == 1 ? 0 : 2) + int(direction[axis] < 0.0);
            if ((enabledFaces & (1u << face)) == 0u) continue;
            vec3 point = clamp(origin + direction * minDistance, 0.0, 1.0);
            vec2 tangents = axis == 0 ? point.yz : axis == 1 ? point.xz : point.xy;
            distance = minDistance;
            normal[axis] = -sign(direction[axis]);
            mat3x2 uvFrame = veiledSceneUvFrame(face, model, false);
            uv = uvFrame * vec3(1.0, tangents);
            if (shadingFrame) {
                spriteBounds = veiledTerrainSpriteBounds(header + ivec2(1 + face * int(VEILED_SCENE_TERRAIN_QUAD_TEXELS), 0));
                vec3 edgeU = axis == 0 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
                vec3 edgeV = axis == 2 ? vec3(0.0, 1.0, 0.0) : vec3(0.0, 0.0, 1.0);
                tangentFrame = veiledTangentFrame(normal, edgeU, edgeV, uvFrame[1], uvFrame[2]);
            }
            return 1;
        }
        return 0;
    }
    if (quadCount > VEILED_SCENE_TERRAIN_MAX_QUADS) return -1;

    int status = 0;
    uint hitFace = VEILED_SCENE_CUBE_FACES;
    bool hitCutout = false;
    for (int i = 0; i < int(quadCount); ++i) {
        if (workBudget <= 0) return -2;
        workBudget--;
        ivec2 base = header + ivec2(1 + i * int(VEILED_SCENE_TERRAIN_QUAD_TEXELS), 0);
        uvec4 first = texelFetch(veiledSceneCubeFacesTex, base, 0);
        uint face = first.w & 7u;
        if (face < VEILED_SCENE_CUBE_FACES && (enabledFaces & (1u << face)) == 0u) continue;
        bool cutout = (first.w & VEILED_SCENE_TERRAIN_CUTOUT) != 0u;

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
            if (!veiledSceneTriangle(origin, direction, positions[0], positions[b], positions[c], true,
                    candidate, weights, candidateNormal)) continue;
            if (candidate < cellEventLowerTime(minDistance) || candidate > cellEventUpperTime(distance)) continue;
            if (status != 0) {
                bool coplanar = shadingFrame && face == hitFace && face < VEILED_SCENE_CUBE_FACES
                    && cutout != hitCutout && candidate >= cellEventLowerTime(distance);
                const uint planarOverlay = VEILED_SCENE_TERRAIN_PLANAR_VALID | VEILED_SCENE_TERRAIN_PLANAR_OVERLAY;
                bool layeredFace = coplanar && (veiledSceneFaceLayers(int(face), model) & planarOverlay) == planarOverlay;
                if (layeredFace ? !cutout : candidate >= distance) continue;
            }

            vec2 uv0 = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, base + ivec2(1, 0), 0).xy);
            vec2 uv1 = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, base + ivec2(2 * b + 1, 0), 0).xy);
            vec2 uv2 = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, base + ivec2(2 * c + 1, 0), 0).xy);
            vec2 candidateUv = mat3x2(uv0, uv1, uv2) * weights;
            vec4 candidateSprite = veiledTerrainSpriteBounds(base);
            if (cutout) {
                if (workBudget <= 0) return -2;
                workBudget--;
                float lod = log2(max(footprint + candidate * spread, 1.0));
                vec2 span = candidateSprite.zw - candidateSprite.xy;
                vec4 sampleColor;
                if (any(lessThanEqual(span, vec2(0.0))) || !veiledSampleBlockSprite(candidateSprite,
                        veiledBlockSpriteSize(candidateSprite), (candidateUv - candidateSprite.xy) / span,
                        lod, veiledBlockAtlasMip, sampleColor)) return -1;
                if (!veiledCoveredByCutout(sampleColor.a, veiledTerrainCutout)) continue;
            }

            status = 1;
            distance = clamp(candidate, minDistance, maxDistance);
            hitFace = face;
            hitCutout = cutout;
            normal = candidateNormal;
            uv = candidateUv;
            spriteBounds = candidateSprite;
            if (shadingFrame) {
                tangentFrame = veiledTangentFrame(normal, positions[b] - positions[0], positions[c] - positions[0],
                    uv1 - uv0, uv2 - uv0);
            }
            tinted = (first.w & VEILED_SCENE_TERRAIN_TINTED) != 0u;
            if (anyHit) return 1;
        }
    }
    return status;
}

#endif
