#ifndef VEILED_SCENE_ACTORS_GLSL
#define VEILED_SCENE_ACTORS_GLSL

#include "/lib/scene/hit.glsl"
#include "/lib/scene/triangle.glsl"
#include "/lib/scene/actor_texture.glsl"
#include "/lib/lpv/coordinates.glsl"
#ifdef VEILED_REFLECTIONS_ACTIVE
#include "/lib/reflection/hit_color.glsl"
#endif

uniform bool veiledTraceSceneReady;
uniform bool veiledSceneIncludesActors;
uniform sampler2D veiledSceneActorAtlasTex;

struct VeiledActorInstance {
    ivec2 geometry;
    mat3 toLocal;
    vec4 textureTransform;
    uvec4 surface;
    uvec3 appearance;
    uvec2 identity;
    ivec2 actorPart;
};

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
            float near = min(a, b);
            float far = max(a, b);
            const float rounding = 4.0 / 16777216.0;
            if (!isinf(near)) near -= max(abs(near) * rounding, 1e-36);
            if (!isinf(far)) far += max(abs(far) * rounding, 1e-36);
            entry = max(entry, near);
            exit = min(exit, far);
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

void veiledActorIncomplete(float entry, uint status, inout VeiledSceneHit result) {
    if (entry > result.distance || (entry == result.distance && result.status == VEILED_TRACE_UNKNOWN)) return;
    result.distance = entry;
    result.status = status;
}

// Any-hit traces keep the full segment after an uncertainty, so a later opaque blocker still decides visibility.
void veiledActorUncertain(bool anyHit, float entry, uint status, inout VeiledSceneHit result) {
    if (!anyHit) veiledActorIncomplete(entry, status, result);
    else if (result.status == VEILED_TRACE_CLEAR_SEGMENT
            || (result.status == VEILED_TRACE_BUDGET && status == VEILED_TRACE_UNKNOWN)) result.status = status;
}

void veiledActorTriangle(VeiledActorInstance instance, int triangle, vec3 origin, vec3 direction,
        float minDistance, float footprint, float spread, bool anyHit, inout VeiledSceneHit result) {
    int column = instance.geometry.x;
    int row = instance.geometry.y + triangle;
    bool rigid = column == int(VEILED_SCENE_ACTOR_RIGID_COLUMN);
    uvec4 metadata = rigid ? instance.surface : veiledActorTexel(6, row);
    vec4 a = uintBitsToFloat(veiledActorTexel(column, row));
    vec4 b = uintBitsToFloat(veiledActorTexel(column + 2, row));
    vec4 c = uintBitsToFloat(veiledActorTexel(column + 4, row));
    bool cull = (metadata.x & 1u) != 0u;
    bool mirrored = rigid && instance.appearance.z != 0u;
    float distance;
    vec3 weights, normal;
    if (!veiledSceneTriangle(origin, direction, a.xyz, mirrored ? c.xyz : b.xyz, mirrored ? b.xyz : c.xyz,
            cull, distance, weights, normal)) return;
    if (distance < minDistance || distance > result.distance) return;
    if (!anyHit && distance == result.distance
            && (result.status == VEILED_TRACE_UNKNOWN || result.status == VEILED_TRACE_BUDGET)) return;

    if ((metadata.x & 4u) != 0u) {
        veiledActorUncertain(anyHit, distance, VEILED_TRACE_UNKNOWN, result);
        return;
    }

    if (mirrored) weights = weights.xzy;
    uvec4 aData = veiledActorTexel(column + 1, row);
    uvec4 bData = veiledActorTexel(column + 3, row);
    uvec4 cData = veiledActorTexel(column + 5, row);
    vec2 uvA = vec2(a.w, uintBitsToFloat(aData.x));
    vec2 uvB = vec2(b.w, uintBitsToFloat(bData.x));
    vec2 uvC = vec2(c.w, uintBitsToFloat(cData.x));
    vec2 uv = uvA * weights.x + uvB * weights.y + uvC * weights.z;
    if (rigid) uv = uv * instance.textureTransform.xy + instance.textureTransform.zw;
    ivec2 lower = veiledActorPackedPoint(metadata.z), upper = veiledActorPackedPoint(metadata.w);
    vec2 spriteSize = vec2(upper - lower + 1);
    vec2 spriteUv = (uv - vec2(lower)) / spriteSize;
    uint surfaceId = metadata.x >> VEILED_SCENE_ACTOR_MATERIAL_SHIFT;
    int controlSlot = -1;
    vec4 sampleColor;
#ifdef VEILED_REFLECTIONS_ACTIVE
    if (footprint > 0.0) {
        int packedSlot = int((metadata.x >> VEILED_SCENE_ACTOR_CONTROL_SHIFT) & VEILED_SCENE_ACTOR_CONTROL_MASK) - 1;
        controlSlot = veiledReflectionSlotForSprite(int(surfaceId), packedSlot);
    }
    if (controlSlot >= 0) {
        float lod = log2(max(footprint + distance * spread, 1.0));
        if (!veiledReflectionSpriteColor(controlSlot, spriteUv, lod, sampleColor)) {
            veiledActorUncertain(anyHit, distance, VEILED_TRACE_UNKNOWN, result);
            return;
        }
    } else
#endif
    {
        ivec2 pixel = clamp(ivec2(floor(uv)), lower, upper);
        sampleColor = texelFetch(veiledSceneActorAtlasTex, pixel, 0);
    }
    vec4 tint = rigid ? veiledActorColor(instance.appearance.x) : veiledActorColor(aData.y) * weights.x
        + veiledActorColor(bData.y) * weights.y + veiledActorColor(cData.y) * weights.z;
    vec4 color = sampleColor * tint;
    if (color.a <= 0.0 || color.a < uintBitsToFloat(metadata.y)) return;
    if ((metadata.x & 8u) != 0u || ((metadata.x & 2u) != 0u && color.a < 1.0 - 1e-6)) {
        veiledActorUncertain(anyHit, distance, VEILED_TRACE_UNKNOWN, result);
        return;
    }

    if (result.status == VEILED_TRACE_HIT && distance == result.distance) return;
    result.status = VEILED_TRACE_HIT;
    result.distance = distance;
    result.kind = VEILED_SCENE_HIT_ACTOR;
    result.surfaceId = surfaceId;
    result.controlSlot = controlSlot;
    result.sourceKey = instance.identity.x;
    result.appearanceRevision = instance.identity.y;
    result.rigidActorHit = ivec3(0);
    if (!anyHit && rigid && (metadata.x & 15u) <= 1u
            && color.a == 1.0 && all(greaterThan(weights, vec3(0.001)))) {
        result.rigidActorHit = ivec3(instance.actorPart, triangle);
    }
    result.normal = rigid ? normalize(transpose(instance.toLocal) * normal) : normal;
    result.tangentFrame = vec4(0.0);
#ifdef VEILED_REFLECTIONS_ACTIVE
    if (controlSlot >= 0 && veiledPhysicalMaterial(int(surfaceId)).lookup == veiledMappedMaterialLookup) {
        vec3 edgeU = b.xyz - a.xyz;
        vec3 edgeV = c.xyz - a.xyz;
        vec2 uvScale = 1.0 / spriteSize;
        bool frameValid = true;
        if (rigid) {
            float transformDet = determinant(instance.toLocal);
            frameValid = transformDet != 0.0 && !isnan(transformDet) && !isinf(transformDet);
            if (frameValid) {
                mat3 toWorld = inverse(instance.toLocal);
                edgeU = toWorld * edgeU;
                edgeV = toWorld * edgeV;
                uvScale *= instance.textureTransform.xy;
            }
        }
        if (frameValid) {
            result.tangentFrame = veiledTangentFrame(result.normal, edgeU, edgeV,
                (uvB - uvA) * uvScale, (uvC - uvA) * uvScale);
        }
    }
#endif
    result.uv = spriteUv;
    result.tint = color;
    result.lightLevels = rigid ? veiledActorLight(instance.appearance.y) : veiledActorLight(aData.z) * weights.x
        + veiledActorLight(bData.z) * weights.y + veiledActorLight(cData.z) * weights.z;
    result.emission = float((metadata.x >> 4u) & 15u) / 15.0;
}

uint veiledActorTreeWord(ivec2 geometry, int word) {
    int row = geometry.y + word / 3;
    int column = geometry.x + 1 + 2 * (word % 3);
    return veiledActorTexel(column, row).w;
}

float veiledActorTreeChild(ivec2 geometry, int node, vec3 origin, vec3 direction, float minDistance, float maxDistance,
        out ivec2 children) {
    int word = node * int(VEILED_SCENE_ACTOR_NODE_WORDS);
    uvec3 low = uvec3(veiledActorTreeWord(geometry, word), veiledActorTreeWord(geometry, word + 1),
        veiledActorTreeWord(geometry, word + 2));
    uvec3 high = uvec3(veiledActorTreeWord(geometry, word + 4), veiledActorTreeWord(geometry, word + 5),
        veiledActorTreeWord(geometry, word + 6));
    float entry = veiledActorBoundsEntry(origin, direction, uintBitsToFloat(low), uintBitsToFloat(high),
        minDistance, maxDistance);
    children = ivec2(0);
    if (entry <= maxDistance) {
        children = ivec2(veiledActorTreeWord(geometry, word + 3), veiledActorTreeWord(geometry, word + 7));
    }
    return entry;
}

void veiledTraceActorMesh(VeiledActorInstance instance, vec3 origin, vec3 direction, float minDistance,
        float entry, ivec2 children, float footprint, float spread, bool anyHit, inout int work,
        inout VeiledSceneHit result) {
    ivec2 pendingChildren[VEILED_SCENE_ACTOR_TREE_STACK];
    float pendingEntry[VEILED_SCENE_ACTOR_TREE_STACK];
    int pending = 0;

    for (;;) {
        if (entry <= result.distance) {
            if (children.y < 0) {
                int end = children.x - children.y;
                for (int triangle = children.x; triangle < end; triangle++) {
                    if (work <= 0) {
                        veiledActorUncertain(anyHit, entry, VEILED_TRACE_BUDGET, result);
                        break;
                    }
                    work--;
                    veiledActorTriangle(instance, triangle, origin, direction, minDistance, footprint, spread, anyHit,
                        result);
                    if (anyHit && result.status == VEILED_TRACE_HIT) return;
                }
            } else if (work >= 2 && pending < int(VEILED_SCENE_ACTOR_TREE_STACK)) {
                work -= 2;
                ivec2 left, right;
                float nearEntry = veiledActorTreeChild(instance.geometry, children.x, origin, direction,
                    minDistance, result.distance, left);
                float farEntry = veiledActorTreeChild(instance.geometry, children.y, origin, direction,
                    minDistance, result.distance, right);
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
                veiledActorUncertain(anyHit, entry, VEILED_TRACE_BUDGET, result);
            }
        }

        if (pending == 0) break;
        entry = pendingEntry[--pending];
        children = pendingChildren[pending];
    }
}

void veiledTraceActorLeaf(int row, uint partCount, vec3 origin, vec3 direction, float minDistance,
        float entry, float footprint, float spread, bool anyHit, inout int workBudget, inout VeiledSceneHit result) {
    uvec4 metadata = veiledActorTexel(2, row);
    if (metadata.x != 0u) {
        veiledActorUncertain(anyHit, entry, VEILED_TRACE_UNKNOWN, result);
        return;
    }
    uvec2 partRange = veiledActorTexel(3, row).xy;
    if (partRange.x > partRange.y || partRange.y > partCount) {
        veiledActorUncertain(anyHit, minDistance, VEILED_TRACE_UNKNOWN, result);
        return;
    }
    uvec2 identity = veiledActorTexel(int(VEILED_SCENE_ACTOR_IDENTITY_TEXEL), row).xy;
    if (metadata.w != 0u) {
        VeiledActorInstance dynamicMesh = VeiledActorInstance(ivec2(0, VEILED_SCENE_ACTOR_TRIANGLE_START),
            mat3(1.0), vec4(0.0), uvec4(0u), uvec3(0u), identity, ivec2(0));
        veiledTraceActorMesh(dynamicMesh, origin, direction, minDistance, entry, ivec2(metadata.yz),
            footprint, spread, anyHit, workBudget, result);
        if (anyHit && result.status == VEILED_TRACE_HIT) return;
    }
    int rejected = 0;
    for (int part = int(partRange.x); part < int(partRange.y); part++) {
        if (workBudget <= 0) {
            veiledActorUncertain(anyHit, entry, VEILED_TRACE_BUDGET, result);
            break;
        }
        int column = int(VEILED_SCENE_ACTOR_PART_COLUMN);
        uvec4 partLow = veiledActorTexel(column, part);
        uvec4 partHigh = veiledActorTexel(column + 1, part);
        float partEntry = veiledActorBoundsEntry(origin, direction, uintBitsToFloat(partLow.xyz),
            uintBitsToFloat(partHigh.xyz), minDistance, result.distance);
        // Visibility rays charge one unit per four rejected parts, since a rejection costs only two fetches.
        if (partEntry > result.distance) {
            if (!anyHit || (++rejected & 3) == 0) workBudget--;
            continue;
        }
        workBudget--;

        vec4 x = uintBitsToFloat(veiledActorTexel(column + 2, part));
        vec4 y = uintBitsToFloat(veiledActorTexel(column + 3, part));
        vec4 z = uintBitsToFloat(veiledActorTexel(column + 4, part));
        mat3 toLocal = transpose(mat3(x.xyz, y.xyz, z.xyz));
        VeiledActorInstance instance = VeiledActorInstance(ivec2(VEILED_SCENE_ACTOR_RIGID_COLUMN, 0),
            toLocal, uintBitsToFloat(veiledActorTexel(column + 5, part)), veiledActorTexel(column + 6, part),
            veiledActorTexel(column + int(VEILED_SCENE_ACTOR_PART_APPEARANCE_TEXEL), part).xyz,
            identity, ivec2(row, part + 1));
        veiledTraceActorMesh(instance, toLocal * origin + vec3(x.w, y.w, z.w), toLocal * direction,
            minDistance, partEntry, ivec2(partLow.w, partHigh.w), footprint, spread, anyHit, workBudget, result);
        if (anyHit && result.status == VEILED_TRACE_HIT) return;
    }
}

// Visibility rays pass anyHit to stop at the first opaque hit instead of searching for the nearest one.
VeiledSceneHit veiledTraceActors(vec3 origin, vec3 direction, float minDistance, float maxDistance,
        float footprint, float spread, bool anyHit, int translatedActor, vec3 translation, inout int workBudget) {
    VeiledSceneHit result = veiledEmptySceneHit(VEILED_TRACE_CLEAR_SEGMENT, maxDistance);
    if (!veiledSceneIncludesActors) return result;
    if (!veiledActorTextureMatches()) {
        veiledActorIncomplete(minDistance, VEILED_TRACE_UNKNOWN, result);
        return result;
    }

    uvec4 anchor = veiledActorTexel(int(VEILED_SCENE_ACTOR_ANCHOR_TEXEL), 0);
    ivec3 cameraOffset = cameraPositionInt - ivec3(anchor.xyz);
    if (anchor.w == 0u || any(greaterThan(abs(cameraOffset), ivec3(VEILED_SCENE_ACTOR_ANCHOR_RADIUS)))) {
        veiledActorIncomplete(minDistance, VEILED_TRACE_UNKNOWN, result);
        return result;
    }
    vec3 anchoredOrigin = origin + (vec3(cameraOffset) + cameraPositionFract);
    uvec4 header = veiledActorTexel(0, 0);
    uint expectedNodes = header.x == 0u ? 0u : 2u * header.x - 1u;
    if (header.y > 1u || (header.y != 0u && !anyHit)
            || header.x > VEILED_SCENE_ACTOR_BOUNDS || header.z > VEILED_SCENE_ACTOR_PARTS
            || header.w > VEILED_SCENE_ACTOR_INDEX_CAPACITY || header.w != expectedNodes) {
        veiledActorIncomplete(minDistance, VEILED_TRACE_UNKNOWN, result);
        return result;
    }

    // A known opaque hit still proves occlusion when other actors are missing from the index.
    if (header.y != 0u) result.status = VEILED_TRACE_UNKNOWN;
    if (translatedActor > 0) {
        if (uint(translatedActor) > header.x) {
            veiledActorIncomplete(minDistance, VEILED_TRACE_UNKNOWN, result);
            return result;
        }
        veiledTraceActorLeaf(translatedActor, header.z, anchoredOrigin - translation, direction, minDistance,
            minDistance, footprint, spread, anyHit, workBudget, result);
    }
    int column = int(VEILED_SCENE_ACTOR_INDEX_COLUMN);
    int end = int(header.w);
    int node = 0;
    while (node < end) {
        if (workBudget <= 0) {
            veiledActorUncertain(anyHit, minDistance, VEILED_TRACE_BUDGET, result);
            break;
        }
        workBudget--;

        uvec4 low = veiledActorTexel(column, node);
        uvec4 high = veiledActorTexel(column + 1, node);
        int link = int(low.w);
        int escape = int(high.w);
        bool leaf = link > 0;
        vec3 lower = uintBitsToFloat(low.xyz);
        vec3 upper = uintBitsToFloat(high.xyz);
        if (escape <= node || escape > end || (node == 0 && escape != end)
                || any(isnan(lower)) || any(isinf(lower)) || any(isnan(upper)) || any(isinf(upper))
                || any(greaterThan(lower, upper))) {
            veiledActorUncertain(anyHit, minDistance, VEILED_TRACE_UNKNOWN, result);
            break;
        }
        bool validLink = leaf ? uint(link) <= header.x && escape == node + 1
            : link < -(node + 1) && link > -escape;
        if (!validLink) {
            veiledActorUncertain(anyHit, minDistance, VEILED_TRACE_UNKNOWN, result);
            break;
        }

        float entry = veiledActorBoundsEntry(anchoredOrigin, direction, lower, upper, minDistance, result.distance);
        if (entry > result.distance) {
            node = escape;
            continue;
        }
        if (leaf && link != translatedActor) {
            if (workBudget <= 0) {
                veiledActorUncertain(anyHit, minDistance, VEILED_TRACE_BUDGET, result);
                break;
            }
            workBudget--;
            veiledTraceActorLeaf(link, header.z, anchoredOrigin, direction, minDistance, entry,
                footprint, spread, anyHit, workBudget, result);
            if (anyHit && result.status == VEILED_TRACE_HIT) break;
        }
        node++;
    }
    if (result.status == VEILED_TRACE_HIT) {
        result.cell = ivec3(floor(lpvPosition(origin + direction * result.distance)));
    }
    return result;
}

VeiledSceneHit veiledTraceActors(vec3 origin, vec3 direction, float minDistance, float maxDistance,
        float footprint, float spread, bool anyHit, inout int workBudget) {
    return veiledTraceActors(origin, direction, minDistance, maxDistance, footprint, spread,
        anyHit, 0, vec3(0.0), workBudget);
}

#endif
