#ifndef VEILED_SCENE_ACTORS_GLSL
#define VEILED_SCENE_ACTORS_GLSL

#include "/lib/scene/hit.glsl"

uniform bool veiledTraceSceneReady;
uniform usampler2D veiledSceneActorMeshTex;
uniform sampler2D veiledSceneActorAtlasTex;

const uint VEILED_SCENE_ACTOR_MATERIAL = 0xfffffffeu;
const int VEILED_SCENE_ACTOR_TRIANGLE_START = 1 + int(VEILED_SCENE_ACTOR_LIMIT);

uvec4 veiledActorTexel(int column, int row) {
    return texelFetch(veiledSceneActorMeshTex, ivec2(column, row), 0);
}

float veiledActorBoundsEntry(vec3 origin, vec3 direction, vec3 lower, vec3 upper,
        float minDistance, float maxDistance) {
    float entry = minDistance;
    float exit = maxDistance;
    for (int axis = 0; axis < 3; axis++) {
        if (abs(direction[axis]) < 1e-8) {
            if (origin[axis] < lower[axis] || origin[axis] > upper[axis]) return maxDistance;
        } else {
            float a = (lower[axis] - origin[axis]) / direction[axis];
            float b = (upper[axis] - origin[axis]) / direction[axis];
            entry = max(entry, min(a, b));
            exit = min(exit, max(a, b));
        }
    }
    return entry <= exit ? entry : maxDistance;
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
    vec3 ab = b.xyz - a.xyz;
    vec3 ac = c.xyz - a.xyz;
    vec3 perpendicular = cross(direction, ac);
    float determinant = dot(ab, perpendicular);
    bool cull = (metadata.x & 1u) != 0u;
    if (cull ? determinant <= 1e-8 : abs(determinant) <= 1e-8) return;
    vec3 fromA = origin - a.xyz;
    vec3 crossA = cross(fromA, ab);
    vec2 barycentric = vec2(dot(fromA, perpendicular), dot(direction, crossA)) / determinant;
    if (any(lessThan(barycentric, vec2(0.0))) || barycentric.x + barycentric.y > 1.0) return;
    float distance = dot(ac, crossA) / determinant;
    if (distance < minDistance || distance >= result.distance) return;

    if ((metadata.x & 4u) != 0u) {
        result.status = VEILED_TRACE_INCOMPLETE;
        result.distance = distance;
        return;
    }

    uvec4 aData = veiledActorTexel(1, row);
    uvec4 bData = veiledActorTexel(3, row);
    uvec4 cData = veiledActorTexel(5, row);
    vec3 weights = vec3(1.0 - barycentric.x - barycentric.y, barycentric);
    vec2 uv = vec2(a.w, uintBitsToFloat(aData.x)) * weights.x
        + vec2(b.w, uintBitsToFloat(bData.x)) * weights.y
        + vec2(c.w, uintBitsToFloat(cData.x)) * weights.z;
    ivec2 pixel = clamp(ivec2(floor(uv)), veiledActorPackedPoint(metadata.z), veiledActorPackedPoint(metadata.w));
    vec4 sampleColor = texelFetch(veiledSceneActorAtlasTex, pixel, 0);
    vec4 tint = veiledActorColor(aData.y) * weights.x
        + veiledActorColor(bData.y) * weights.y + veiledActorColor(cData.y) * weights.z;
    vec4 color = sampleColor * tint;
    if (color.a <= 0.0 || color.a < uintBitsToFloat(metadata.y)) return;
    result.distance = distance;
    if ((metadata.x & 8u) != 0u || ((metadata.x & 2u) != 0u && color.a < 1.0 - 1e-6)) {
        result.status = VEILED_TRACE_INCOMPLETE;
        return;
    }

    result.status = VEILED_TRACE_HIT;
    result.material = VEILED_SCENE_ACTOR_MATERIAL;
    result.normal = normalize(cross(ab, ac)) * sign(determinant);
    result.uv = uv;
    result.tint = color;
    result.lightLevels = veiledActorLight(aData.z) * weights.x
        + veiledActorLight(bData.z) * weights.y + veiledActorLight(cData.z) * weights.z;
    result.cell = ivec3(floor(lpvPosition(origin + direction * distance)));
}

VeiledSceneHit veiledTraceActors(vec3 origin, vec3 direction, float minDistance, float maxDistance, inout int workBudget) {
    VeiledSceneHit result = VeiledSceneHit(VEILED_TRACE_MISS, maxDistance, vec3(0.0), vec2(0.0),
        vec4(1.0), 0u, vec2(0.0), ivec3(0), clearFog());
    uvec2 header = veiledActorTexel(0, 0).xy;
    if (header.y != 0u || header.x > VEILED_SCENE_ACTOR_LIMIT) {
        result.status = VEILED_TRACE_INCOMPLETE;
        result.distance = minDistance;
        return result;
    }

    for (int row = 1; row <= int(header.x); row++) {
        uvec4 low = veiledActorTexel(0, row);
        uvec4 high = veiledActorTexel(1, row);
        float entry = veiledActorBoundsEntry(origin, direction, uintBitsToFloat(low.xyz),
            uintBitsToFloat(high.xyz), minDistance, result.distance);
        if (entry >= result.distance) continue;
        if (veiledActorTexel(2, row).x != 0u || int(high.w) > workBudget) {
            result.status = VEILED_TRACE_INCOMPLETE;
            result.distance = entry;
            continue;
        }
        workBudget -= int(high.w);
        int first = VEILED_SCENE_ACTOR_TRIANGLE_START + int(low.w);
        int end = first + int(high.w);
        for (int triangle = first; triangle < end; triangle++) {
            veiledActorTriangle(triangle, origin, direction, minDistance, result);
        }
    }
    return result;
}

#endif
