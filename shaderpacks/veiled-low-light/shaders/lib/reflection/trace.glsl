#ifndef VEILED_REFLECTION_TRACE_GLSL
#define VEILED_REFLECTION_TRACE_GLSL

#include "/lib/reflection/surface.glsl"
#include "/lib/scene/trace.glsl"
#include "/lib/localLight.glsl"
#include "/lib/lpv/sample.glsl"
#include "/lib/lpv/secondary_sample.glsl"

const int VEILED_REFLECTION_COMPLETE = 0;
const int VEILED_REFLECTION_DEPTH_LIMIT = 1;
const int VEILED_REFLECTION_INCOMPLETE = 2;

struct VeiledReflection {
    int status;
    vec3 radiance;
    float unresolved;
    uint history;
};

#ifdef VEILED_TAA_ACTIVE
uniform int veiledOpticalHistoryGeneration;

uint veiledReflectionHistory(VeiledSceneHit hit) {
    uvec3 world = uvec3(hit.cell + cameraPositionInt - lpvSize / 2);
    uvec2 tile = uvec2(hit.uv * 4096.0);
    uvec3 normal = uvec3(round((hit.normal + 1.0) * 127.0));
    uint hash = world.x * 0x9e3779b9u ^ world.y * 0x85ebca6bu ^ world.z * 0xc2b2ae35u;
    hash ^= (tile.x + tile.y * 4099u) * 0x27d4eb2du;
    hash ^= (normal.x + normal.y * 257u + normal.z * 66049u) * 0x165667b1u;
    hash ^= hit.material * 0xd3a2646cu ^ uint(veiledOpticalHistoryGeneration) * 0x9e3779b1u;
    hash ^= uint(REFLECTION_DEPTH) * 0x846ca68bu;
    hash ^= (uint(worldDay) * 24000u + uint(worldTime)) * 0x94d049bbu;
    hash ^= uint(round(rainStrength * 255.0)) * 0x369dea0fu;
    hash ^= hash >> 16u;
    hash *= 0x7feb352du;
    return (hash & 0x7fffffu) + 2u;
}
#endif

float veiledReflectionRandom(inout uint state) {
    state ^= state << 13u;
    state ^= state >> 17u;
    state ^= state << 5u;
    return float(state & 0xffffffu) / 16777216.0;
}

vec3 veiledSampleReflection(vec3 mirror, vec3 moments, inout uint random) {
    if (veiledReflectionRandom(random) * (moments.x + moments.y) < moments.x || moments.y <= 0.0) {
        return mirror;
    }

    // A normalized cosine-power lobe around the mirror axis. Samples below the geometric normal are absorbed.
    float slope = max(moments.z / moments.y, 1.0 / 65025.0);
    float exponent = clamp(2.0 / (slope * slope) - 2.0, 0.0, 65535.0);
    float cosine = pow(max(veiledReflectionRandom(random), 1.0 / 16777216.0), 1.0 / (exponent + 1.0));
    float sine = sqrt(max(1.0 - cosine * cosine, 0.0));
    float phase = 6.28318530718 * veiledReflectionRandom(random);
    vec3 reference = abs(mirror.y) < 0.95 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 tangent = normalize(cross(reference, mirror));
    return normalize(mirror * cosine + sine * (tangent * cos(phase) + cross(mirror, tangent) * sin(phase)));
}

vec3 veiledReflectionHitLight(VeiledSceneHit hit, vec3 point, float strength, float lod) {
    vec3 albedo = toLinear(veiledSceneAlbedo(hit, lod));
    float sky = hit.lightLevels.y * hit.lightLevels.y;
    vec3 receiver = point + hit.normal * lightReceiverOffset;
    vec3 vanilla = vanillaBlockIrradiance(hit.lightLevels.x);
    vec3 block = colourOnlyBlockLight(vanilla, sampleLightVolume(receiver));
    block = resolveSecondaryBlockLight(receiver, hit.normal, block);
    vec3 radiance = (1.0 - strength) * albedo * (sky * skyIrradiance() + block);

#ifdef EMISSIVE_BLOCKS
    uint glow = hit.material == VEILED_SCENE_ACTOR_MATERIAL ? 0u : materialGlow(materialRecord(int(hit.material)));
    if (glow != 0u) {
        float emission = glow == 2u ? 2.4 : 3.3 * smoothstep(0.30, 0.72, luminance(albedo));
        radiance += albedo * emission;
    }
#endif
    return radiance;
}

VeiledReflection veiledTraceReflection(vec3 point, vec3 normal, vec3 incident, vec3 moments, float initialLod) {
    vec3 radiance = vec3(0.0);
    float throughput = 1.0;
    float footprint = exp2(initialLod);
    int work = REFLECTION_WORK;
    int actorWork = REFLECTION_WORK * 4;
    uvec2 pixel = uvec2(gl_FragCoord.xy);
    uint random = (pixel.x * 0x9e3779b9u ^ pixel.y * 0x85ebca6bu) | 1u;
    const float rayOffset = 0.002;

    for (int bounce = 0; bounce < REFLECTION_DEPTH; ++bounce) {
        float strength = moments.x + moments.y;
        if (strength <= 0.0 || dot(incident, normal) >= 0.0) {
            return VeiledReflection(VEILED_REFLECTION_COMPLETE, radiance, 0.0, 0u);
        }
        vec3 mirror = reflect(incident, normal);
        vec3 direction = veiledSampleReflection(mirror, moments, random);
        if (dot(direction, normal) <= 0.0) return VeiledReflection(VEILED_REFLECTION_COMPLETE, radiance, 0.0, 0u);

        throughput *= strength;
        vec3 origin = point + normal * rayOffset;
        float spread = 16.0 * length(direction - mirror);
        VeiledSceneHit hit = veiledTraceScene(origin, direction, rayOffset, 32.0, footprint, spread, work, actorWork);
        radiance += throughput * hit.medium.radiance;
        throughput *= hit.medium.transmittance;
        if (hit.status != VEILED_TRACE_HIT) return VeiledReflection(VEILED_REFLECTION_INCOMPLETE, radiance, throughput, 0u);
        footprint += hit.distance * spread;
        point = origin + direction * hit.distance;
        float lod = log2(max(footprint, 1.0));
        bool actor = hit.material == VEILED_SCENE_ACTOR_MATERIAL;
        moments = actor ? vec3(0.0) : veiledReflectionMoments(int(hit.material), hit.uv, lod);
        radiance += throughput * veiledReflectionHitLight(hit, point, moments.x + moments.y, lod);
        if (moments.x + moments.y <= 0.0) {
            uint history = 0u;
#ifdef VEILED_TAA_ACTIVE
            if (bounce == 0 && !actor) history = veiledReflectionHistory(hit);
#endif
            return VeiledReflection(VEILED_REFLECTION_COMPLETE, radiance, 0.0, history);
        }

        normal = hit.normal;
        incident = direction;
    }
    return VeiledReflection(VEILED_REFLECTION_DEPTH_LIMIT, radiance, 0.0, 0u);
}

bool veiledBlendReflection(int materialId, vec2 uv, float lod, vec3 point, vec3 normal,
        vec3 incident, bool transparent, inout vec3 radiance, inout float opacity,
        out uint history, out float retainedDiffuse) {
    history = 0u;
    retainedDiffuse = 1.0;
    vec3 moments = veiledReflectionMoments(materialId, uv, lod);
    float strength = moments.x + moments.y;
    if (strength <= 0.0 || dot(incident, normal) >= 0.0) return false;
    if (!veiledTraceSceneReady) return true;

    VeiledReflection reflected = veiledTraceReflection(point, normal, incident, moments, lod);
    float reflectedStrength = strength - reflected.unresolved;
    history = reflected.history;
    if (reflectedStrength <= 0.0 && all(equal(reflected.radiance, vec3(0.0)))) return true;

    if (transparent && reflectedStrength > 0.0) {
        float coverage = opacity * (1.0 - reflectedStrength);
        opacity = coverage + reflectedStrength;
        radiance = (radiance * coverage + reflected.radiance) / opacity;
    } else {
        retainedDiffuse = 1.0 - reflectedStrength;
        radiance = radiance * retainedDiffuse + reflected.radiance;
    }
    return true;
}

#endif
