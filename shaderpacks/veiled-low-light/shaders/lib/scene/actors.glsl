#ifndef VEILED_SCENE_ACTORS_GLSL
#define VEILED_SCENE_ACTORS_GLSL

#include "/lib/scene/hit.glsl"
#include "/lib/scene/triangle.glsl"

uniform bool veiledTraceSceneReady;
uniform usampler2D veiledSceneActorMeshTex;
uniform sampler2D veiledSceneActorAtlasTex;

const uint VEILED_SCENE_ACTOR_MATERIAL = 0xfffffffeu;
const int VEILED_SCENE_ACTOR_TRIANGLE_START = 1 + int(VEILED_SCENE_ACTOR_BOUNDS);

uvec4 veiledActorTexel(int column, int row) {
    return texelFetch(veiledSceneActorMeshTex, ivec2(column, row), 0);
}

float veiledActorBoundsEntry(vec3 origin, vec3 direction, vec3 lower, vec3 upper,
        float minDistance, float maxDistance) {
    float entry = minDistance;
    float exit = maxDistance;
    for (int axis = 0; axis < 3; axis++) {
        if (direction[axis] == 0.0) {
            if (origin[axis] < lower[axis] || origin[axis] > upper[axis]) return 1e30;
        } else {
            float a = (lower[axis] - origin[axis]) / direction[axis];
            float b = (upper[axis] - origin[axis]) / direction[axis];
            entry = max(entry, min(a, b));
            exit = min(exit, max(a, b));
        }
    }
    return entry <= exit ? entry : 1e30;
}

ivec2 veiledActorPackedPoint(uint bits) {
    return ivec2(bits & 65535u, bits >> 16);
}

vec2 veiledActorLight(uint bits) {
    return vec2(veiledActorPackedPoint(bits)) / 240.0;
}

vec4 veiledActorColor(uint bits) {
    return vec4((uvec4(bits) >> uvec4(16u, 8u, 0u, 24u)) & 255u) / 255.0;
}

void veiledActorTriangle(int row, vec3 origin, vec3 direction, float minDistance, inout VeiledSceneHit result) {
    uvec4 metadata = veiledActorTexel(6, row);
    vec4 a = uintBitsToFloat(veiledActorTexel(0, row));
    vec4 b = uintBitsToFloat(veiledActorTexel(2, row));
    vec4 c = uintBitsToFloat(veiledActorTexel(4, row));
    bool cull = (metadata.x & 1u) != 0u;
    float distance;
    vec3 weights, normal;
    if (!veiledSceneTriangle(origin, direction, a.xyz, b.xyz, c.xyz, cull, distance, weights, normal)) return;
    if (distance < minDistance || distance > result.distance) return;
    if (distance == result.distance && (result.status == VEILED_TRACE_UNKNOWN || result.status == VEILED_TRACE_BUDGET)) return;

    if ((metadata.x & 4u) != 0u) {
        result.status = VEILED_TRACE_UNKNOWN;
        result.distance = distance;
        return;
    }

    uvec4 aData = veiledActorTexel(1, row);
    uvec4 bData = veiledActorTexel(3, row);
    uvec4 cData = veiledActorTexel(5, row);
    vec2 uv = vec2(a.w, uintBitsToFloat(aData.x)) * weights.x
        + vec2(b.w, uintBitsToFloat(bData.x)) * weights.y
        + vec2(c.w, uintBitsToFloat(cData.x)) * weights.z;
    ivec2 pixel = clamp(ivec2(floor(uv)), veiledActorPackedPoint(metadata.z), veiledActorPackedPoint(metadata.w));
    vec4 sampleColor = texelFetch(veiledSceneActorAtlasTex, pixel, 0);
    vec4 tint = veiledActorColor(aData.y) * weights.x
        + veiledActorColor(bData.y) * weights.y + veiledActorColor(cData.y) * weights.z;
    vec4 color = sampleColor * tint;
    if (color.a <= 0.0 || color.a < uintBitsToFloat(metadata.y)) return;
    if ((metadata.x & 8u) != 0u || ((metadata.x & 2u) != 0u && color.a < 1.0 - 1e-6)) {
        result.status = VEILED_TRACE_UNKNOWN;
        result.distance = distance;
        return;
    }

    if (result.status == VEILED_TRACE_HIT && distance == result.distance) return;
    result.status = VEILED_TRACE_HIT;
    result.distance = distance;
    result.material = VEILED_SCENE_ACTOR_MATERIAL;
    result.normal = normal;
    result.uv = uv;
    result.tint = color;
    result.lightLevels = veiledActorLight(aData.z) * weights.x
        + veiledActorLight(bData.z) * weights.y + veiledActorLight(cData.z) * weights.z;
    result.emission = float((metadata.x >> 4u) & 15u) / 15.0;
    result.cell = ivec3(floor(lpvPosition(origin + direction * distance)));
}

uint veiledActorTreeWord(int word) {
    int row = VEILED_SCENE_ACTOR_TRIANGLE_START + word / 3;
    int column = 1 + 2 * (word % 3);
    return veiledActorTexel(column, row).w;
}

float veiledActorTreeChild(int node, vec3 origin, vec3 direction, float minDistance, float maxDistance,
        out ivec2 children) {
    int word = node * int(VEILED_SCENE_ACTOR_NODE_WORDS);
    uvec3 low = uvec3(veiledActorTreeWord(word), veiledActorTreeWord(word + 1), veiledActorTreeWord(word + 2));
    uvec3 high = uvec3(veiledActorTreeWord(word + 4), veiledActorTreeWord(word + 5), veiledActorTreeWord(word + 6));
    float entry = veiledActorBoundsEntry(origin, direction, uintBitsToFloat(low), uintBitsToFloat(high),
        minDistance, maxDistance);
    children = ivec2(0);
    if (entry <= maxDistance) {
        children = ivec2(veiledActorTreeWord(word + 3), veiledActorTreeWord(word + 7));
    }
    return entry;
}

void veiledActorIncomplete(float entry, uint status, inout VeiledSceneHit result) {
    if (entry > result.distance || (entry == result.distance && result.status == VEILED_TRACE_UNKNOWN)) return;
    result.distance = entry;
    result.status = status;
}

void veiledTraceActorMesh(vec3 origin, vec3 direction, float minDistance, float entry, ivec2 children,
        inout int work, inout VeiledSceneHit result) {
    ivec2 pendingChildren[VEILED_SCENE_ACTOR_TREE_STACK];
    float pendingEntry[VEILED_SCENE_ACTOR_TREE_STACK];
    int pending = 0;

    for (;;) {
        if (entry <= result.distance) {
            if (children.y < 0) {
                int first = VEILED_SCENE_ACTOR_TRIANGLE_START + children.x;
                int end = first - children.y;
                for (int triangle = first; triangle < end; triangle++) {
                    if (work <= 0) {
                        veiledActorIncomplete(entry, VEILED_TRACE_BUDGET, result);
                        break;
                    }
                    work--;
                    veiledActorTriangle(triangle, origin, direction, minDistance, result);
                }
            } else if (work >= 2 && pending < int(VEILED_SCENE_ACTOR_TREE_STACK)) {
                work -= 2;
                ivec2 left, right;
                float nearEntry = veiledActorTreeChild(children.x, origin, direction, minDistance, result.distance, left);
                float farEntry = veiledActorTreeChild(children.y, origin, direction, minDistance, result.distance, right);
                if (farEntry < nearEntry) {
                    float distance = nearEntry;
                    nearEntry = farEntry;
                    farEntry = distance;
                    ivec2 swap = left;
                    left = right;
                    right = swap;
                }
                if (farEntry <= result.distance) {
                    pendingEntry[pending] = farEntry;
                    pendingChildren[pending++] = right;
                }
                if (nearEntry <= result.distance) {
                    entry = nearEntry;
                    children = left;
                    continue;
                }
            } else {
                veiledActorIncomplete(entry, VEILED_TRACE_BUDGET, result);
            }
        }

        if (pending == 0) break;
        entry = pendingEntry[--pending];
        children = pendingChildren[pending];
    }
}

VeiledSceneHit veiledTraceActors(vec3 origin, vec3 direction, float minDistance, float maxDistance, inout int workBudget) {
    VeiledSceneHit result = VeiledSceneHit(VEILED_TRACE_CLEAR_SEGMENT, maxDistance, vec3(0.0), vec2(0.0),
        vec4(1.0), 0u, vec2(0.0), ivec3(0), 0.0, false, clearFog());
    uvec2 header = veiledActorTexel(0, 0).xy;
    if (header.y != 0u || header.x > VEILED_SCENE_ACTOR_BOUNDS) {
        result.status = VEILED_TRACE_UNKNOWN;
        result.distance = minDistance;
        return result;
    }

    for (int row = 1; row <= int(header.x); row++) {
        uvec4 low = veiledActorTexel(0, row);
        uvec4 high = veiledActorTexel(1, row);
        float entry = veiledActorBoundsEntry(origin, direction, uintBitsToFloat(low.xyz),
            uintBitsToFloat(high.xyz), minDistance, result.distance);
        if (entry > result.distance) continue;
        uvec3 metadata = veiledActorTexel(2, row).xyz;
        if (metadata.x != 0u) {
            veiledActorIncomplete(entry, VEILED_TRACE_UNKNOWN, result);
        } else {
            veiledTraceActorMesh(origin, direction, minDistance, entry, ivec2(metadata.yz), workBudget, result);
        }
    }
    return result;
}

#endif
