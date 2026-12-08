#ifndef VEILED_REFLECTION_TRACE_GLSL
#define VEILED_REFLECTION_TRACE_GLSL

#include "/lib/material/receiver.glsl"
#include "/lib/scene/exterior.glsl"
#include "/lib/lighting/surface.glsl"
#include "/lib/optics/water_interface.glsl"
#include "/lib/reflection/sample_flags.glsl"
#include "/lib/reflection/guide.glsl"
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
#include "/lib/temporal/reprojection.glsl"
#endif

struct VeiledReflection {
    uint status;
    vec3 knownRadiance;
    uint exteriorRevision;
    bool environmentPrefixUntinted;
    bool terminalApproximation;
    bool pathCorrespondenceValid;
    uint firstSurfaceKey;
    uint roughActorKey;
    bool hasFirstHit;
    vec3 firstHit;
    bool planarHistoryValid;
    vec3 virtualPoint;
    uint planarPathKey;
    uint translatedActorPath;
    uint actorGuideFlags;
    ReflectionDependencies dependencies;
};

bool veiledReflectionComplete(uint status) {
    return status == VEILED_TRACE_HIT || status == VEILED_TRACE_ENVIRONMENT_ESCAPE;
}

bool veiledFirstBounceEnvironment(VeiledReflection result, float roughness) {
    return result.status == VEILED_TRACE_ENVIRONMENT_ESCAPE
        && !result.hasFirstHit && !result.terminalApproximation && result.environmentPrefixUntinted
        && result.exteriorRevision > 0u && result.exteriorRevision <= VEILED_REFLECTION_EXACT_INTEGER
        && result.dependencies.complete && roughness >= veiledMinGgxAlpha;
}

uint veiledReflectionSurfaceKey(VeiledSceneHit hit) {
    uvec3 normal = uvec3(round((hit.normal + 1.0) * 127.0));
    uint hash = uint(hit.kind) * 0x9e3779b9u ^ hit.surfaceId * 0xd3a2646cu;
    hash ^= (normal.x + normal.y * 257u + normal.z * 66049u) * 0x165667b1u;
    if (hit.kind == VEILED_SCENE_HIT_ACTOR) {
        if (hit.sourceKey == 0u || hit.appearanceRevision == 0u) return 0u;
        hash ^= hit.sourceKey * 0x85ebca6bu ^ hit.appearanceRevision * 0xc2b2ae35u;
    } else {
        uvec3 world = uvec3(hit.cell + cameraPositionInt - lpvSize / 2);
        hash ^= world.x * 0x9e3779b9u ^ world.y * 0x85ebca6bu ^ world.z * 0xc2b2ae35u;
    }
    hash ^= hash >> 16u;
    hash *= 0x7feb352du;
    return hash % VEILED_REFLECTION_EXACT_INTEGER + 1u;
}

#if defined(VEILED_TAA_ACTIVE) && defined(VEILED_TEMPORAL_MOTION_ACTIVE)
uint veiledReflectionHistory(uint surfaceKey, int receiverMaterial, vec3 receiverNormal, bool terminal) {
    uvec3 receiver = uvec3(round((receiverNormal + 1.0) * 127.0));
    uint hash = surfaceKey ^ uint(veiledOpticalHistoryGeneration) * 0x9e3779b1u;
    hash ^= (receiver.x + receiver.y * 257u + receiver.z * 66049u) * 0x27d4eb2du;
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
    if (directScenePublished(frameCounter) && directCoverageMargin(lightingPoint) > 1.0) {
        dependencies = veiledUnionDependencies(dependencies,
            veiledReflectionRegion(lightingPoint, lightingPoint, directDiscoveryRadius));
    }
}
#endif

vec3 veiledReflectionHitLight(VeiledSceneHit hit, vec3 point, vec3 shadingNormal, vec3 outgoing, float strength,
        float lod, VeiledPhysicalMaterial material, bool terminal, bool alreadyLit, int bounce, out bool valid, out float directCoverage,
        out bool translationLighting, out uint analyticalEmitters, inout ReflectionDependencies dependencies) {
    vec3 albedo;
    translationLighting = false;
    analyticalEmitters = 0u;
    valid = veiledSceneAlbedo(hit, lod, albedo);
    if (!valid) return vec3(0.0);
    albedo = toLinear(albedo);
    vec4 volume;
    DirectLightReceiver receiver = DirectLightReceiver(hit.normal, shadingNormal, outgoing, material);
    vec3 lightingPoint = point + hit.normal * lightReceiverOffset;
#if defined(VEILED_REFLECTION_DENOISE_ACTIVE) && defined(VEILED_ACTOR_BLOCKERS)
    veiledAddLightDependencies(lightingPoint, dependencies);
#endif
    DirectLightEvaluation evaluation = evaluateDirectLightAtSurface(lightingPoint, receiver, false, bounce,
        veiledReferenceDirectSampling());
    vec3 block = veiledComposeBlockLight(evaluation, hit.lightLevels, point, hit.normal, shadingNormal, false, volume);
    vec3 localSpecular = evaluation.coveredSpecularRadiance;
    directCoverage = evaluation.replacementWeight;
    // Partial and fading indirect light cannot certify history or spatial reuse.
    if (veiledSecondaryUnstable) dependencies.complete = false;
    translationLighting = hit.lightLevels.y == 0.0 && all(equal(block, vanillaBlockIrradiance(hit.lightLevels.x)));
#if defined(VEILED_REFLECTION_DENOISE_ACTIVE) && defined(VEILED_ACTOR_BLOCKERS)
    if (directCoverage > 0.0 && evaluation.actorFlags != 0u) dependencies.complete = false;
#endif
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
        analyticalEmitters = terms.analyticalEmitters;
        vec3 radiance = diffuse * terms.diffuseMultiplier + terms.emission + terms.directSpecular;
        if (terminal) {
            vec3 incoming = ambientSky * skyAccess;
            bool terminalReady = true;
#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
            SecondarySample indirect = sampleSecondaryRadiance(lightingPoint);
            terminalReady = indirect.complete && indirect.exact;
            if (terminalReady) incoming += indirect.radiance;
#endif
            valid = valid && terminalReady;
            if (terminalReady) {
                radiance += material.coverage * veiledGgxReflectance(material, dot(shadingNormal, outgoing)) * incoming;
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
bool veiledExactActorReflection(VeiledSceneHit candidate, VeiledSceneHit sampled) {
    return candidate.status == VEILED_TRACE_HIT && candidate.kind == VEILED_SCENE_HIT_ACTOR
        && all(equal(candidate.rigidActorHit, sampled.rigidActorHit))
        && all(equal(candidate.tint, sampled.tint)) && dot(candidate.normal, sampled.normal) > 0.999
        && candidate.incidentMedium == VEILED_SCENE_MEDIUM_AIR
        && all(equal(candidate.surfaceTransmission, vec3(1.0)))
        && candidate.medium.transmittance == 1.0 && all(equal(candidate.medium.radiance, vec3(0.0)));
}

void veiledTranslatedActorReflection(VeiledSceneHit hit, vec3 receiver, vec3 normal, vec3 direction,
        float distance, float offset, float footprint, inout int work, inout int actorWork, inout VeiledReflection result) {
    if (hit.rigidActorHit.y <= 0 || hit.incidentMedium != VEILED_SCENE_MEDIUM_AIR
            || any(notEqual(hit.surfaceTransmission, vec3(1.0)))
            || hit.medium.transmittance != 1.0 || any(notEqual(hit.medium.radiance, vec3(0.0)))) return;

    int part = hit.rigidActorHit.y - 1;
    int column = int(VEILED_SCENE_ACTOR_PART_COLUMN);
    uint actor = veiledActorTexel(column + int(VEILED_SCENE_ACTOR_PART_APPEARANCE_TEXEL), part).w;
    if (actor == 0u || actor != hit.sourceKey) return;

    uvec4 motion = veiledActorTexel(column + int(VEILED_SCENE_ACTOR_PART_TRANSLATION_TEXEL), part);
    vec3 translation = uintBitsToFloat(motion.xyz);
    vec3 probeOrigin = receiver;
    vec3 probeDirection = direction;
    float probeDistance = distance;
    int translatedActor = 0;
    for (int probe = 0; probe < 2; ++probe) {
        VeiledSceneHit exact = veiledTraceScene(probeOrigin, probeDirection, offset, min(probeDistance + offset, 32.0),
            footprint, 0.0, VEILED_SCENE_MEDIUM_AIR, translatedActor, translation, work, actorWork);
        if (!veiledExactActorReflection(exact, hit)) return;
        if (probe == 1) {
            if (abs(exact.distance - probeDistance) > 0.002) return;
            result.actorGuideFlags |= VEILED_REFLECTION_GUIDE_ACTOR_PREVIOUS_VISIBLE;
            if (any(notEqual(translation, vec3(0.0)))) result.actorGuideFlags |= VEILED_REFLECTION_GUIDE_ACTOR_MOVING;
            result.dependencies = veiledUnionDependencies(result.dependencies,
                veiledReflectionRegion(probeOrigin, probeOrigin + probeDirection * probeDistance, offset));
            return;
        }

        result.virtualPoint = receiver + exact.distance * reflect(direction, normal);
        result.translatedActorPath = veiledReflectionActorPath(uint(part + 1), uint(exact.rigidActorHit.z));
        result.actorGuideFlags = VEILED_REFLECTION_GUIDE_ACTOR_TRANSLATION;
        if (motion.w == 0u || motion.w > VEILED_SCENE_ACTOR_PARTS || veiledCameraDelta.w != 1.0) return;

        vec3 previousEye = -transpose(mat3(gbufferPreviousModelView)) * gbufferPreviousModelView[3].xyz
            - veiledCameraDelta.xyz;
        vec3 toVirtual = result.virtualPoint + reflect(translation, normal) - previousEye;
        float towardPlane = dot(normal, toVirtual);
        if (towardPlane >= -1e-5) return;
        float intersection = dot(normal, receiver - previousEye) / towardPlane;
        if (!(intersection > 0.0 && intersection < 1.0)) return;

        probeOrigin = previousEye + intersection * toVirtual;
        vec3 previousHit = receiver + direction * exact.distance + translation;
        vec3 oldVector = previousHit - probeOrigin;
        probeDistance = length(oldVector);
        if (!(probeDistance > offset && probeDistance <= 32.0)) return;
        probeDirection = oldVector / probeDistance;
        translatedActor = exact.rigidActorHit.x;
        hit = exact;
    }
}
#endif

VeiledReflection veiledTraceReflection(vec3 point, vec3 normal, vec3 shadingNormal, vec3 incident,
        vec3 moments, VeiledPhysicalMaterial material, int receiverMaterial, float initialLod, bool reconstruct,
        float directCoverage, bool primaryWater, vec3 waterReflection, float angularFootprint, uint analyticalEmitters) {
    vec3 throughput = vec3(1.0);
    float footprint = exp2(initialLod);
    int work = REFLECTION_WORK;
    int actorWork = REFLECTION_WORK * 4;
    vec3 receiverCell = point + cameraPositionFract;
    uvec3 worldCell = uvec3(cameraPositionInt + ivec3(floor(receiverCell)));
    uvec3 withinCell = uvec3(floor(fract(receiverCell) * 64.0));
    uint seed = worldCell.x * 0x9e3779b9u ^ worldCell.y * 0x85ebca6bu ^ worldCell.z * 0xc2b2ae35u;
    seed ^= (withinCell.x | (withinCell.y << 6u) | (withinCell.z << 12u)) * 0x27d4eb2du;
    seed ^= uint(receiverMaterial) * 0x165667b1u;
    seed = (seed ^ (seed >> 16u)) * 0x7feb352du;
    uint random = (seed ^ (seed >> 15u)) | 1u;
    const float rayOffset = 0.002;
#if defined(VEILED_TAA_ACTIVE) && defined(VEILED_TEMPORAL_MOTION_ACTIVE)
    bool planarMirror = material.kind == 0 ? moments.y == 0.0
        : material.alpha < veiledMinGgxAlpha && distance(shadingNormal, normal) < 1e-4;
#endif
    bool waterInterface = false;
    uint medium = primaryWater
        ? (isEyeInWater == 1 ? VEILED_SCENE_MEDIUM_WATER : VEILED_SCENE_MEDIUM_AIR)
        : VEILED_SCENE_MEDIUM_UNKNOWN;
    uint transmittedMedium = VEILED_SCENE_MEDIUM_UNKNOWN;
    VeiledReflection result = VeiledReflection(VEILED_TRACE_UNKNOWN, vec3(0.0), 0u, false, false, true, 0u, 0u,
        false, vec3(0.0), false, vec3(0.0), 0u, 0u, 0u, veiledIncompleteDependencies());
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
            VeiledDielectricInterface optics = veiledInterface(incident, normal,
                veiledMediumIor(medium), veiledMediumIor(transmittedMedium));
            if (veiledReflectionRandom(random) < optics.reflectance) {
                direction = optics.reflectedDirection;
            } else {
                direction = optics.transmittedDirection;
                medium = transmittedMedium;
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
        VeiledSceneHit hit = veiledTraceEnvironment(origin, direction, rayOffset, 32.0, footprint, spread, medium, work, actorWork);
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
        if (reconstruct) {
            result.dependencies = veiledUnionDependencies(result.dependencies,
                veiledReflectionRegion(origin, origin + direction * hit.distance, rayOffset));
        }
#endif
        vec3 mediumRadiance = throughput * hit.medium.radiance;
        if (any(isnan(mediumRadiance)) || any(isinf(mediumRadiance))) return result;
        result.knownRadiance += mediumRadiance;
        if (any(notEqual(hit.surfaceTransmission, vec3(1.0)))) result.pathCorrespondenceValid = false;
        throughput *= hit.medium.transmittance * hit.surfaceTransmission;
        if (hit.status == VEILED_TRACE_ENVIRONMENT_ESCAPE) {
            vec3 environment;
            if (!veiledEnvironmentRadiance(hit, origin, direction, angularFootprint, analyticalEmitters, environment)) return result;
            vec3 contribution = throughput * environment;
            if (any(isnan(contribution)) || any(isinf(contribution))) return result;
            result.knownRadiance += contribution;
            result.status = hit.status;
            result.exteriorRevision = hit.exteriorRevision;
            result.environmentPrefixUntinted = bounce == 0 && !primaryWater && !waterInterface
                && hit.incidentMedium == VEILED_SCENE_MEDIUM_AIR
                && all(equal(hit.surfaceTransmission, vec3(1.0)));
            result.pathCorrespondenceValid = false;
            return result;
        }
        if (hit.status != VEILED_TRACE_HIT) {
            result.status = hit.status;
            return result;
        }
        footprint += hit.distance * spread;
        vec3 receiver = point + normal * lightReceiverOffset;
        bool directSpecularCovered = directCoverage == 1.0 && material.kind != 0 && material.alpha >= veiledMinGgxAlpha;
        point = origin + direction * hit.distance;
        if (bounce == 0) {
            result.hasFirstHit = true;
            result.firstHit = point;
            result.firstSurfaceKey = veiledReflectionSurfaceKey(hit);
        }
        medium = hit.incidentMedium;
        waterInterface = hit.kind == VEILED_SCENE_HIT_WATER_INTERFACE;
        if (waterInterface) {
            transmittedMedium = hit.transmittedMedium;
            result.pathCorrespondenceValid = false;
            directCoverage = 0.0;
            analyticalEmitters = 0u;
            if (bounce == REFLECTION_DEPTH - 1)
                return result;
            normal = hit.normal;
            incident = direction;
            continue;
        }
        float lod = log2(max(footprint, 1.0));
        bool actor = hit.kind == VEILED_SCENE_HIT_ACTOR;
        bool firstActorSegment = actor && bounce == 0 && result.pathCorrespondenceValid && result.firstSurfaceKey != 0u;
        if (actor && (bounce != 0 || result.firstSurfaceKey == 0u)) result.pathCorrespondenceValid = false;
#if defined(VEILED_TAA_ACTIVE) && defined(VEILED_TEMPORAL_MOTION_ACTIVE)
        if (actor && !planarMirror) result.pathCorrespondenceValid = false;
#endif
        material = veiledPhysicalMaterial(int(hit.surfaceId));
        vec3 hitShadingNormal = hit.normal;
        if (material.lookup == veiledMappedMaterialLookup) {
            vec4 controls = actor ? veiledSurfaceSpriteControls(hit.controlSlot, hit.uv, lod)
                : veiledSurfaceTerrainControls(int(hit.surfaceId), hit.spriteBounds, hit.uv, lod);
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
            int materialId = int(hit.surfaceId);
            moments = veiledReflectionSprites(materialId).y == 0 ? veiledConstantReflection(materialId)
                : veiledSurfaceTerrainControls(materialId, hit.spriteBounds, hit.uv, lod).rgb;
        }
        bool terminal = bounce == REFLECTION_DEPTH - 1;
        float hitStrength = moments.x + moments.y;
        bool continues = material.kind != 0 ? material.coverage > 0.0 : hitStrength > 0.0;
        if (actor && continues && !terminal) result.pathCorrespondenceValid = false;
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
        bool lightingValid, translationLighting;
        vec3 hitRadiance = veiledReflectionHitLight(hit, point, hitShadingNormal, -direction, terminal ? 0.0 : hitStrength,
            lod, material, terminal && continues, alreadyLit, bounce, lightingValid, directCoverage, translationLighting,
            analyticalEmitters, result.dependencies);
        if (!lightingValid || any(isnan(hitRadiance)) || any(isinf(hitRadiance))) return result;
        vec3 contribution = throughput * hitRadiance;
        if (any(isnan(contribution)) || any(isinf(contribution))) return result;
        result.knownRadiance += contribution;
        // Lower-bound indirect light at this hit is shown here but never reused spatially or through history.
        if (veiledSecondaryUnstable) result.pathCorrespondenceValid = false;
        if (terminal || !continues) {
            bool bounded = terminal && continues;
#if defined(VEILED_TAA_ACTIVE) && defined(VEILED_TEMPORAL_MOTION_ACTIVE)
            float hitFacing = dot(direction, hit.normal);
            if (planarMirror && bounce == 0 && result.firstSurfaceKey != 0u && (!actor || reconstruct) && abs(hitFacing) >= 0.05
                    && all(equal(hit.surfaceTransmission, vec3(1.0)))
                    && !veiledSecondaryUnstable) {
                vec3 planePoint = origin - normal * rayOffset;
                // Intersect the secondary plane without the self-intersection offset.
                float distance = hit.distance + rayOffset * dot(normal, hit.normal) / hitFacing;
                if (distance > rayOffset) {
                    result.planarHistoryValid = true;
                    result.virtualPoint = planePoint + distance * reflect(direction, normal);
                    result.planarPathKey = veiledReflectionHistory(result.firstSurfaceKey, receiverMaterial, normal, bounded);
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
                    if (actor && !continues && material.kind == 0 && hit.controlSlot < 0 && translationLighting
                            && result.dependencies.complete && !primaryWater && all(equal(shadingNormal, normal))
                            && spread == 0.0) {
                        veiledTranslatedActorReflection(hit, planePoint, normal, direction, distance, rayOffset,
                            footprint, work, actorWork, result);
                    }
#endif
                }
            }
#endif
            result.status = VEILED_TRACE_HIT;
            if (firstActorSegment && !result.planarHistoryValid && !veiledSecondaryUnstable) result.roughActorKey = hit.sourceKey;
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
        bool reconstruct, float directCoverage, float angularFootprint, uint analyticalEmitters,
        out float strength, out float roughness, out VeiledReflection result) {
    result = VeiledReflection(VEILED_TRACE_CLEAR_SEGMENT, vec3(0.0), 0u, false, false, false, 0u, 0u,
        false, vec3(0.0), false, vec3(0.0), 0u, 0u, 0u, veiledIncompleteDependencies());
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
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (water) {
        uint medium = isEyeInWater == 1 ? VEILED_SCENE_MEDIUM_WATER : VEILED_SCENE_MEDIUM_AIR;
        vec3 outward;
        if (!veiledRasterWaterNormal(point, normal, incident, uint(materialId), medium, outward)) {
            result.status = VEILED_TRACE_UNKNOWN;
            return true;
        }
    }
#endif
    if (veiledTraceSceneReady) {
        result = veiledTraceReflection(point, normal, shadingNormal, incident, moments, material, materialId, lod,
            reconstruct, directCoverage, water, optics.reflectedDirection, angularFootprint, analyticalEmitters);
        if (any(isnan(result.knownRadiance)) || any(isinf(result.knownRadiance))) {
            result.status = VEILED_TRACE_UNKNOWN;
            result.knownRadiance = vec3(0.0);
            result.exteriorRevision = 0u;
        }
    } else {
        result.status = VEILED_TRACE_UNKNOWN;
    }

    return true;
}

uint veiledReflectionFlags(VeiledReflection result, float roughness) {
    if (!veiledReflectionComplete(result.status)) return 0u;

    uint flags = VEILED_REFLECTION_SAMPLE_COMPLETE;
    bool roughSpatial = !result.planarHistoryValid && roughness >= veiledMinGgxAlpha && result.firstSurfaceKey != 0u
        && (result.pathCorrespondenceValid || result.roughActorKey != 0u);
    if (roughSpatial) flags |= VEILED_REFLECTION_SPATIAL_ELIGIBLE;
    if (result.pathCorrespondenceValid && result.dependencies.complete && ((roughSpatial && result.roughActorKey == 0u) || result.planarHistoryValid)) {
        flags |= VEILED_REFLECTION_HISTORY_ELIGIBLE;
    }
    if (veiledFirstBounceEnvironment(result, roughness)) flags |= VEILED_REFLECTION_HISTORY_ELIGIBLE;
    if (result.hasFirstHit) flags |= VEILED_REFLECTION_HAS_FIRST_HIT;
    if (result.planarHistoryValid) flags |= VEILED_REFLECTION_PLANAR_VALID;
    if (result.status == VEILED_TRACE_ENVIRONMENT_ESCAPE) flags |= VEILED_REFLECTION_ENVIRONMENT;
    if (result.terminalApproximation) flags |= VEILED_REFLECTION_TERMINAL_APPROXIMATION;
    return flags;
}

#endif
