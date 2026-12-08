#ifndef VEILED_REFLECTION_TRACE_GLSL
#define VEILED_REFLECTION_TRACE_GLSL

#include "/lib/material/receiver.glsl"
#include "/lib/scene/trace.glsl"
#include "/lib/lighting/surface.glsl"
#include "/lib/optics/water_interface.glsl"
#include "/lib/reflection/sample_flags.glsl"
#include "/lib/reflection/guide.glsl"

struct VeiledReflection {
    uint status;
    vec3 radiance;
    bool terminalApproximation;
    bool staticPath;
    bool hasFirstHit;
    vec3 firstHit;
    uint firstHitKind;
    uint firstSourceKey;
    int segments;
    bool planarHistoryValid;
    vec3 virtualPoint;
    uint planarPathKey;
    ReflectionDependencies dependencies;
};

VeiledReflection veiledEmptyReflection(uint status, bool staticPath) {
    return VeiledReflection(status, vec3(0.0), false, staticPath,
        false, vec3(0.0), VEILED_SCENE_HIT_TERRAIN, 0u, 0,
        false, vec3(0.0), 0u, veiledIncompleteDependencies());
}

bool veiledReflectionComplete(uint status) {
    return status == VEILED_TRACE_HIT || status == VEILED_TRACE_ENVIRONMENT_ESCAPE;
}

#if defined(VEILED_TAA_ACTIVE) && defined(VEILED_TEMPORAL_MOTION_ACTIVE)

uint veiledReflectionHistory(VeiledSceneHit hit, int receiverMaterial, vec3 receiverNormal, bool terminal) {
    uvec3 world = uvec3(hit.cell + cameraPositionInt - lpvSize / 2);
    uvec3 normal = uvec3(round((hit.normal + 1.0) * 127.0));
    uvec3 receiver = uvec3(round((receiverNormal + 1.0) * 127.0));
    uint hash = world.x * 0x9e3779b9u ^ world.y * 0x85ebca6bu ^ world.z * 0xc2b2ae35u;
    hash ^= (normal.x + normal.y * 257u + normal.z * 66049u) * 0x165667b1u;
    hash ^= (receiver.x + receiver.y * 257u + receiver.z * 66049u) * 0x27d4eb2du;
    hash ^= hit.surfaceId * 0xd3a2646cu ^ uint(veiledOpticalHistoryGeneration) * 0x9e3779b1u;
    hash ^= uint(receiverMaterial) * 0x7feb352du ^ uint(terminal) * 0xa24baed5u;
    hash ^= uint(REFLECTION_DEPTH) * 0x846ca68bu;
    hash ^= hash >> 16u;
    hash *= 0x7feb352du;
    return hash % (VEILED_TEMPORAL_ACTOR_FIRST_OWNER - 2u) + 2u;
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

#if defined(VEILED_REFLECTION_DENOISE_ACTIVE) && defined(VEILED_ACTOR_BLOCKERS)
void veiledAddLightDependencies(vec3 lightingPoint, inout ReflectionDependencies dependencies) {
    if (publishedDirectSceneMatches(frameCounter) && directCoverageMargin(lightingPoint) > 1.0) {
        dependencies = veiledUnionDependencies(dependencies,
            veiledReflectionRegion(lightingPoint, lightingPoint, directRadius + lightReceiverOffset));
    }
}
#endif

vec3 veiledReflectionHitLight(VeiledSceneHit hit, vec3 point, vec3 shadingNormal, vec3 outgoing, float strength,
        float lod, VeiledPhysicalMaterial material, bool terminal, bool alreadyLit, out bool valid, out float directCoverage,
        inout ReflectionDependencies dependencies) {
    valid = true;
    vec3 albedo = toLinear(veiledSceneAlbedo(hit, lod));
    vec4 volume;
    vec3 block = veiledSurfaceBlockLight(hit.lightLevels, point, hit.normal, volume);
    vec3 localSpecular;
    vec3 indirectDiffuse;
    DirectLightReceiver receiver = DirectLightReceiver(hit.normal, shadingNormal, outgoing, material);
    vec3 lightingPoint = point + hit.normal * lightReceiverOffset;
#if defined(VEILED_REFLECTION_DENOISE_ACTIVE) && defined(VEILED_ACTOR_BLOCKERS)
    veiledAddLightDependencies(lightingPoint, dependencies);
#endif
    block = resolveSecondaryBlockLight(lightingPoint, receiver, block, false, localSpecular,
        directCoverage, indirectDiffuse);
    vec3 sky = skyIrradiance();
    vec3 ambientSky = sky;
    vec3 visibility = vec3(1.0);
#ifdef DIRECTIONAL_LIGHTING
    vec3 viewNormal = normalize(transpose(mat3(gbufferModelViewInverse)) * shadingNormal);
    vec3 activeLightView, primary, secondary;
    ambientSky = veiledDirectionalSky(viewNormal, sky, 1.0, activeLightView, primary, secondary);
    if (any(greaterThan(primary, vec3(0.0)))) {
#ifdef VEILED_SURFACE_SHADOWS
        dependencies.complete = false;
        bool gradientValid;
        vec3 biasDebug;
        vec3 raster = projectPlayerToShadow(point);
        visibility = vec3(celestialMapVisibility(point, hit.normal, worldDirectionFromView(activeLightView),
            raster, vec3(0.0), vec3(0.0), vec3(0.0), vec3(0.0), point, false, 0.35,
            gradientValid, biasDebug));
#endif
#ifdef VEILED_CLOUD_SHADOWS
        dependencies.complete = false;
        vec3 viewPoint = transpose(mat3(gbufferModelViewInverse)) * (point - gbufferModelViewInverse[3].xyz);
        visibility *= cloudTransmissionForSurface(viewPoint, activeLightView);
#endif
    }
    sky = ambientSky + secondary + primary * visibility;
#endif
    vec3 diffuse = albedo * veiledSurfaceIrradianceOverPi(hit.lightLevels, 1.0, sky, block);

    if (material.kind != 0) {
        float skyAccess = hit.lightLevels.y * hit.lightLevels.y;
        VeiledReceiverTerms terms = veiledReceiverTerms(material, shadingNormal, outgoing,
            visibility, skyAccess, localSpecular);
        valid = terms.directValid;
        vec3 radiance = diffuse * terms.diffuseMultiplier + terms.emission + terms.directSpecular;
        if (terminal) {
            SecondarySample indirect = sampleSecondaryRadiance(lightingPoint);
            valid = valid && indirect.complete;
            if (indirect.complete) {
                vec3 indirectIrradiance = indirect.maturity * indirect.radiance + ambientSky * skyAccess;
                radiance += material.coverage * veiledGgxReflectance(material, dot(shadingNormal, outgoing)) * indirectIrradiance;
            }
        }
        return radiance;
    }

    vec3 radiance = (1.0 - strength) * diffuse;
#ifdef EMISSIVE_BLOCKS
    if (hit.kind == VEILED_SCENE_HIT_ACTOR) {
        radiance += 2.4 * hit.emission * albedo;
    } else if (!alreadyLit) {
        radiance += veiledSurfaceEmission(albedo, materialGlow(materialRecord(int(hit.surfaceId))));
    }
#endif
    return radiance;
}

#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
uniform int veiledReflectionSceneSerial;
#endif

VeiledReflection veiledTraceReflection(vec3 point, vec3 normal, vec3 shadingNormal, vec3 incident,
        vec3 moments, VeiledPhysicalMaterial material, int receiverMaterial, float initialLod, bool reconstruct,
        float directCoverage, bool primaryWater, vec3 waterReflection) {
    vec3 throughput = vec3(1.0);
    float footprint = exp2(initialLod);
    int work = REFLECTION_WORK;
    int actorWork = REFLECTION_WORK * 4;
    uvec2 pixel = uvec2(gl_FragCoord.xy);
    uint seed = pixel.x * 0x9e3779b9u ^ pixel.y * 0x85ebca6bu;
#if defined(VEILED_REFLECTION_DENOISE_ACTIVE) && VEILED_RENDER_DEBUG != 30
    if (reconstruct) {
        seed ^= uint(frameCounter) * 0xc2b2ae35u ^ uint(veiledReflectionSceneSerial) * 0x27d4eb2du
            ^ uint(receiverMaterial) * 0x165667b1u;
        seed = (seed ^ (seed >> 16u)) * 0x7feb352du;
        seed ^= seed >> 15u;
    }
#endif
    uint random = seed | 1u;
    const float rayOffset = 0.002;
#if defined(VEILED_TAA_ACTIVE) && defined(VEILED_TEMPORAL_MOTION_ACTIVE)
    bool planarMirror = material.kind == 0 ? moments.y == 0.0
        : material.alpha < veiledMinGgxAlpha && distance(shadingNormal, normal) < 1e-4;
#endif
    bool waterInterface = false;
    VeiledReflection result = veiledEmptyReflection(VEILED_TRACE_UNKNOWN, true);
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
    if (reconstruct) result.dependencies = veiledReflectionRegion(point, point, 0.0);
#endif
#if defined(VEILED_REFLECTION_DENOISE_ACTIVE) && defined(VEILED_ACTOR_BLOCKERS)
    if (reconstruct) veiledAddLightDependencies(point + normal * lightReceiverOffset, result.dependencies);
#endif

    for (int bounce = 0; bounce < REFLECTION_DEPTH; ++bounce) {
        vec3 direction;
        vec3 offsetNormal = normal;
        float spread = 0.0;
        if (waterInterface) {
            bool leavingWater = incident.y > 0.0;
            float etaIncident = leavingWater ? veiledWaterIor : 1.0;
            float etaTransmitted = leavingWater ? 1.0 : veiledWaterIor;
            VeiledDielectricInterface optics = veiledInterface(incident, normal, etaIncident, etaTransmitted);
            if (veiledReflectionRandom(random) < optics.reflectance) {
                direction = optics.reflectedDirection;
            } else {
                direction = optics.transmittedDirection;
                throughput *= optics.eta * optics.eta;
                offsetNormal = -normal;
            }
        } else if (material.kind != 0) {
            float u = veiledReflectionRandom(random);
            float v = veiledReflectionRandom(random);
            vec3 weight;
            bool valid;
            veiledSampleGgx(material, shadingNormal, -incident, vec2(u, v), direction, weight, valid);
            if (!valid) return result;
            if (dot(direction, normal) <= 0.0 || all(equal(weight, vec3(0.0)))) {
                result.status = VEILED_TRACE_HIT;
                return result;
            }
            throughput *= material.coverage * weight;
            spread = 16.0 * length(direction - reflect(incident, shadingNormal));
        } else {
            float strength = moments.x + moments.y;
            if (strength <= 0.0 || dot(incident, normal) >= 0.0) {
                result.status = VEILED_TRACE_HIT;
                return result;
            }
            vec3 mirror = primaryWater && bounce == 0 ? waterReflection : reflect(incident, normal);
            direction = veiledSampleReflection(mirror, moments, random);
            if (dot(direction, normal) <= 0.0) {
                result.status = VEILED_TRACE_HIT;
                return result;
            }

            throughput *= strength;
            spread = 16.0 * length(direction - mirror);
        }
        vec3 origin = point + offsetNormal * rayOffset;
        VeiledSceneHit hit = veiledTraceScene(origin, direction, rayOffset, 32.0, footprint, spread, work, actorWork);
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
        if (reconstruct) {
            result.dependencies = veiledUnionDependencies(result.dependencies,
                veiledReflectionRegion(origin, origin + direction * hit.distance, rayOffset));
        }
#endif
        result.radiance += throughput * hit.medium.radiance;
        if (hit.status != VEILED_TRACE_HIT) {
            // Environment radiance requires its own continuation provider.
            result.status = hit.status == VEILED_TRACE_ENVIRONMENT_ESCAPE ? VEILED_TRACE_UNKNOWN : hit.status;
            return result;
        }
        result.segments = bounce + 1;
        throughput *= hit.medium.transmittance;
        footprint += hit.distance * spread;
        vec3 receiver = point + normal * lightReceiverOffset;
        bool directSpecularCovered = directCoverage == 1.0 && material.kind != 0 && material.alpha >= veiledMinGgxAlpha;
        point = origin + direction * hit.distance;
        if (bounce == 0) {
            result.hasFirstHit = true;
            result.firstHit = point;
            result.firstHitKind = hit.kind;
            result.firstSourceKey = hit.sourceKey;
        }
        waterInterface = hit.kind == VEILED_SCENE_HIT_WATER_INTERFACE;
        if (waterInterface) {
            directCoverage = 0.0;
            if (bounce == REFLECTION_DEPTH - 1)
                return result;
            normal = hit.normal;
            incident = direction;
            continue;
        }
        float lod = log2(max(footprint, 1.0));
        bool actor = hit.kind == VEILED_SCENE_HIT_ACTOR;
        result.staticPath = result.staticPath && !actor;
        material = veiledPhysicalMaterial(int(hit.surfaceId));
        vec3 hitShadingNormal = hit.normal;
        if (material.lookup == veiledMappedMaterialLookup) {
            vec4 controls = actor ? veiledSurfaceSpriteControls(hit.controlSlot, hit.uv, lod)
                : veiledSurfaceAtlasControls(int(hit.surfaceId), hit.uv, lod);
            vec2 tangentNormal;
            if (veiledApplyMaterialMap(material, controls, tangentNormal)) {
                vec3 candidate = veiledMappedNormal(hit.normal, hit.tangentFrame, tangentNormal);
                if (dot(candidate, hit.normal) > 0.0 && dot(candidate, direction) < 0.0) {
                    hitShadingNormal = candidate;
                }
            }
            moments = vec3(0.0);
        } else if (actor) {
            moments = hit.controlSlot >= 0 ? veiledSurfaceSpriteControls(hit.controlSlot, hit.uv, lod).rgb
                : veiledConstantReflection(int(hit.surfaceId));
        } else {
            moments = veiledReflectionMoments(int(hit.surfaceId), hit.uv, lod);
        }
        bool terminal = bounce == REFLECTION_DEPTH - 1;
        float hitStrength = moments.x + moments.y;
        bool continues = material.kind != 0 ? material.coverage > 0.0 : hitStrength > 0.0;
        bool alreadyLit = false;
#ifdef EMISSIVE_BLOCKS
        if (directSpecularCovered && hit.kind == VEILED_SCENE_HIT_TERRAIN && material.kind == 0) {
            uint emitter = opticalMaterial(hit.cell);
            if (materialGlow(emitter) != 0u) {
                alreadyLit = veiledDirectTerrainEmitterCovered(veiledTerrainEmitterKey(hit.cell, emitter),
                    receiver, normal);
            }
        }
#endif
        bool lightingValid;
        result.radiance += throughput * veiledReflectionHitLight(hit, point, hitShadingNormal, -direction, terminal ? 0.0 : hitStrength,
            lod, material, terminal && continues, alreadyLit, lightingValid, directCoverage, result.dependencies);
        if (!lightingValid) return result;
        if (terminal || !continues) {
            bool bounded = terminal && continues;
#if defined(VEILED_TAA_ACTIVE) && defined(VEILED_TEMPORAL_MOTION_ACTIVE)
            float hitFacing = dot(direction, hit.normal);
            if (planarMirror && bounce == 0 && !actor && abs(hitFacing) >= 0.05) {
                vec3 planePoint = origin - normal * rayOffset;
                // Intersect the secondary plane without the self-intersection offset.
                float distance = hit.distance + rayOffset * dot(normal, hit.normal) / hitFacing;
                if (distance > rayOffset) {
                    result.planarHistoryValid = true;
                    result.virtualPoint = planePoint + distance * reflect(direction, normal);
                    result.planarPathKey = veiledReflectionHistory(hit, receiverMaterial, normal, bounded);
                }
            }
#endif
            result.status = VEILED_TRACE_HIT;
            result.terminalApproximation = bounded;
            return result;
        }

        normal = hit.normal;
        shadingNormal = hitShadingNormal;
        incident = direction;
    }
    return result;
}

bool veiledReceiverReflection(int materialId, VeiledPhysicalMaterial material, vec2 uv, float lod,
        vec3 point, vec3 normal, vec3 shadingNormal, vec3 incident, bool water, VeiledDielectricInterface optics,
        bool reconstruct, float directCoverage, out float strength, out float roughness, out VeiledReflection result) {
    result = veiledEmptyReflection(VEILED_TRACE_CLEAR_SEGMENT, false);
    roughness = 0.0;
    vec3 moments = veiledReflectionMoments(materialId, uv, lod);
    strength = moments.x + moments.y;
    bool reflective = material.kind == 0 ? strength > 0.0 : material.coverage > 0.0;
    if (water) {
        if (dot(incident, normal) > 0.0) {
            normal = -normal;
            shadingNormal = -shadingNormal;
        }
        if (strength > 0.0) moments *= optics.reflectance / strength;
        strength = optics.reflectance;
    }
    if (!reflective || dot(incident, normal) >= 0.0) return false;

    roughness = material.kind == 0 ? moments.z / max(strength, 1e-6) : material.alpha;
    if (veiledTraceSceneReady) {
        result = veiledTraceReflection(point, normal, shadingNormal, incident, moments, material, materialId, lod,
            reconstruct, directCoverage, water, optics.reflectedDirection);
        if (any(isnan(result.radiance)) || any(isinf(result.radiance))) result.status = VEILED_TRACE_UNKNOWN;
    } else {
        result.status = VEILED_TRACE_UNKNOWN;
    }

    return true;
}

uint veiledReflectionFlags(VeiledReflection result, float roughness) {
    if (!veiledReflectionComplete(result.status)) return 0u;

    uint flags = VEILED_REFLECTION_SAMPLE_COMPLETE;
    bool rough = roughness >= veiledMinGgxAlpha && !result.planarHistoryValid;
    bool environment = result.status == VEILED_TRACE_ENVIRONMENT_ESCAPE;
    bool actorSpatial = result.segments == 1 && result.hasFirstHit
        && result.firstHitKind == VEILED_SCENE_HIT_ACTOR && result.firstSourceKey != 0u;
    if (rough && (result.staticPath || actorSpatial)) {
        flags |= VEILED_REFLECTION_SPATIAL_ELIGIBLE;
    }
    if (result.staticPath && !environment && (rough || result.planarHistoryValid)) {
        flags |= VEILED_REFLECTION_HISTORY_ELIGIBLE;
    }
    if (result.hasFirstHit) flags |= VEILED_REFLECTION_HAS_FIRST_HIT;
    if (result.planarHistoryValid) flags |= VEILED_REFLECTION_PLANAR_VALID;
    if (environment) flags |= VEILED_REFLECTION_ENVIRONMENT;
    if (result.terminalApproximation) flags |= VEILED_REFLECTION_TERMINAL_APPROXIMATION;
    return flags;
}

#endif
