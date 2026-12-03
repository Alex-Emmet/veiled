#ifndef VEILED_REFLECTION_TRACE_GLSL
#define VEILED_REFLECTION_TRACE_GLSL

#include "/lib/reflection/surface.glsl"
#include "/lib/reflection/ggx.glsl"
#include "/lib/scene/trace.glsl"
#include "/lib/lighting/surface.glsl"
#include "/lib/optics/dielectric.glsl"

struct VeiledReflection {
    uint status;
    vec3 radiance;
    bool terminalApproximation;
    bool staticPath;
    vec4 history;
};

bool veiledReflectionComplete(uint status) {
    return status == VEILED_TRACE_HIT;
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

vec3 veiledPhysicalDiffuse(VeiledPhysicalMaterial material, vec3 normal, vec3 outgoing) {
    if (material.kind == 2) return vec3(0.0);
    return material.baseColor * (1.0 - veiledGgxReflectance(material, dot(normal, outgoing)));
}

vec3 veiledPhysicalCelestial(VeiledPhysicalMaterial material, vec3 normal, vec3 outgoing,
        vec3 visibility, float skyAccess, out bool valid) {
    valid = true;
#ifdef DIRECTIONAL_LIGHTING
    if (!hasSkylight || skyAccess == 0.0 || material.alpha < veiledMinGgxAlpha) return vec3(0.0);
    vec3 sun = worldDirectionFromView(sunPosition);
    vec3 moon = worldDirectionFromView(moonPosition);
    bool lunar;
    skyLightDirection(lunar);
    bool sunValid, moonValid;
    vec3 sunResponse = veiledGgxBrdf(material, normal, outgoing, sun, sunValid) * max(dot(normal, sun), 0.0);
    vec3 moonResponse = veiledGgxBrdf(material, normal, outgoing, moon, moonValid) * max(dot(normal, moon), 0.0);
    valid = sunValid && moonValid;
    float scale = veiledPi * 0.60 * mix(1.0, 0.22, rainStrength) * skyAccess;
    return scale * (sunResponse * sunIrradiance(sun.y) * (lunar ? vec3(1.0) : visibility)
        + moonResponse * moonIrradiance() * (lunar ? visibility : vec3(1.0)));
#else
    return vec3(0.0);
#endif
}

vec3 veiledReflectionHitLight(VeiledSceneHit hit, vec3 point, vec3 shadingNormal, vec3 outgoing, float strength,
        float lod, VeiledPhysicalMaterial material, bool terminal, bool alreadyLit, out bool valid, out float directCoverage) {
    valid = true;
    vec3 albedo = toLinear(veiledSceneAlbedo(hit, lod));
    vec4 volume;
    vec3 block = veiledSurfaceBlockLight(hit.lightLevels, point, hit.normal, volume);
    vec3 localSpecular;
    vec3 indirectDiffuse;
    DirectLightReceiver receiver = DirectLightReceiver(hit.normal, shadingNormal, outgoing, material);
    block = resolveSecondaryBlockLight(point + hit.normal * lightReceiverOffset, receiver, block, localSpecular,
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
        bool gradientValid;
        vec3 biasDebug;
        vec3 raster = projectPlayerToShadow(point);
        visibility = vec3(celestialMapVisibility(point, hit.normal, worldDirectionFromView(activeLightView),
            raster, vec3(0.0), vec3(0.0), vec3(0.0), vec3(0.0), point, false, 0.35,
            gradientValid, biasDebug));
#endif
#ifdef VEILED_CLOUD_SHADOWS
        vec3 viewPoint = transpose(mat3(gbufferModelViewInverse)) * (point - gbufferModelViewInverse[3].xyz);
        visibility *= cloudTransmissionForSurface(viewPoint, activeLightView);
#endif
    }
    sky = ambientSky + secondary + primary * visibility;
#endif
    vec3 diffuse = albedo * veiledSurfaceIrradianceOverPi(hit.lightLevels, 1.0, sky, block);

    if (material.kind != 0) {
        float skyAccess = hit.lightLevels.y * hit.lightLevels.y;
        vec3 direct = veiledPhysicalCelestial(material, shadingNormal, outgoing, visibility, skyAccess, valid);
        vec3 radiance = material.emission + localSpecular
            + diffuse * veiledPhysicalDiffuse(material, shadingNormal, outgoing);
        if (valid) radiance += direct;
        if (terminal) {
            SecondarySample indirect = sampleSecondaryRadiance(point + hit.normal * lightReceiverOffset);
            valid = valid && indirect.complete;
            if (indirect.complete) {
                vec3 indirectIrradiance = indirect.maturity * indirect.radiance + ambientSky * skyAccess;
                radiance += veiledGgxReflectance(material, dot(shadingNormal, outgoing)) * indirectIrradiance;
            }
        }
        return mix(diffuse, radiance, material.coverage);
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
uniform bool veiledActorHistoryBlocked;
#endif

VeiledReflection veiledTraceReflection(vec3 point, vec3 normal, vec3 shadingNormal, vec3 incident,
        vec3 moments, VeiledPhysicalMaterial material, int receiverMaterial, float initialLod, bool reconstruct,
        float directCoverage) {
    vec3 radiance = vec3(0.0);
    vec3 throughput = vec3(1.0);
    float footprint = exp2(initialLod);
    int work = REFLECTION_WORK;
    int actorWork = REFLECTION_WORK * 4;
    uvec2 pixel = uvec2(gl_FragCoord.xy);
    uint seed = pixel.x * 0x9e3779b9u ^ pixel.y * 0x85ebca6bu;
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
    if (reconstruct && !veiledActorHistoryBlocked) {
        seed ^= uint(frameCounter) * 0xc2b2ae35u ^ uint(veiledReflectionSceneSerial) * 0x27d4eb2du;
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
    bool staticPath = true;
    vec3 firstHit = vec3(0.0);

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
                float eta = etaIncident / etaTransmitted;
                direction = optics.transmittedDirection;
                throughput *= eta * eta;
                offsetNormal = -normal;
            }
        } else if (material.kind != 0) {
            float u = veiledReflectionRandom(random);
            float v = veiledReflectionRandom(random);
            vec3 weight;
            bool valid;
            veiledSampleGgx(material, shadingNormal, -incident, vec2(u, v), direction, weight, valid);
            if (!valid) return VeiledReflection(VEILED_TRACE_UNKNOWN, radiance, false, staticPath, vec4(0.0));
            if (dot(direction, normal) <= 0.0 || all(equal(weight, vec3(0.0))))
                return VeiledReflection(VEILED_TRACE_HIT, radiance, false, staticPath, vec4(firstHit, 0.0));
            throughput *= material.coverage * weight;
            spread = 16.0 * length(direction - reflect(incident, shadingNormal));
        } else {
            float strength = moments.x + moments.y;
            if (strength <= 0.0 || dot(incident, normal) >= 0.0) {
                return VeiledReflection(VEILED_TRACE_HIT, radiance, false, staticPath, vec4(firstHit, 0.0));
            }
            vec3 mirror = reflect(incident, normal);
            direction = veiledSampleReflection(mirror, moments, random);
            if (dot(direction, normal) <= 0.0)
                return VeiledReflection(VEILED_TRACE_HIT, radiance, false, staticPath, vec4(firstHit, 0.0));

            throughput *= strength;
            spread = 16.0 * length(direction - mirror);
        }
        vec3 origin = point + offsetNormal * rayOffset;
        VeiledSceneHit hit = veiledTraceScene(origin, direction, rayOffset, 32.0, footprint, spread, work, actorWork);
        radiance += throughput * hit.medium.radiance;
        if (hit.status != VEILED_TRACE_HIT) return VeiledReflection(hit.status, radiance, false, staticPath, vec4(0.0));
        throughput *= hit.medium.transmittance;
        footprint += hit.distance * spread;
        vec3 receiver = point + normal * lightReceiverOffset;
        bool directSpecularCovered = directCoverage == 1.0 && material.kind != 0 && material.alpha >= veiledMinGgxAlpha;
        point = origin + direction * hit.distance;
        if (bounce == 0) firstHit = point;
        waterInterface = hit.kind == VEILED_SCENE_HIT_WATER_INTERFACE;
        if (waterInterface) {
            directCoverage = 0.0;
            if (bounce == REFLECTION_DEPTH - 1)
                return VeiledReflection(VEILED_TRACE_UNKNOWN, radiance, false, staticPath, vec4(0.0));
            normal = hit.normal;
            incident = direction;
            continue;
        }
        float lod = log2(max(footprint, 1.0));
        bool actor = hit.kind == VEILED_SCENE_HIT_ACTOR;
        staticPath = staticPath && !actor;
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
        radiance += throughput * veiledReflectionHitLight(hit, point, hitShadingNormal, -direction, terminal ? 0.0 : hitStrength,
            lod, material, terminal && continues, alreadyLit, lightingValid, directCoverage);
        if (!lightingValid) return VeiledReflection(VEILED_TRACE_UNKNOWN, radiance, false, staticPath, vec4(0.0));
        if (terminal || !continues) {
            bool bounded = terminal && continues;
            vec4 history = vec4(firstHit, 0.0);
#if defined(VEILED_TAA_ACTIVE) && defined(VEILED_TEMPORAL_MOTION_ACTIVE)
            float hitFacing = dot(direction, hit.normal);
            if (planarMirror && bounce == 0 && !actor && abs(hitFacing) >= 0.05) {
                vec3 planePoint = origin - normal * rayOffset;
                // Intersect the secondary plane without the self-intersection offset.
                float distance = hit.distance + rayOffset * dot(normal, hit.normal) / hitFacing;
                if (distance > rayOffset) {
                    vec3 virtualPoint = planePoint + distance * reflect(direction, normal);
                    history = vec4(virtualPoint, float(veiledReflectionHistory(hit, receiverMaterial, normal, bounded)));
                }
            }
#endif
            return VeiledReflection(VEILED_TRACE_HIT, radiance, bounded, staticPath, history);
        }

        normal = hit.normal;
        shadingNormal = hitShadingNormal;
        incident = direction;
    }
    return VeiledReflection(VEILED_TRACE_UNKNOWN, radiance, false, staticPath, vec4(0.0));
}

bool veiledBlendReflection(int materialId, VeiledPhysicalMaterial material, vec2 uv, float lod, vec3 point, vec3 normal,
        vec3 shadingNormal, vec3 incident, bool transparent, bool reconstruct, vec3 visibility, float skyAccess, vec3 localSpecular,
        vec4 transmission, float directCoverage,
        inout vec3 radiance, inout float opacity,
        out vec4 history, out vec4 rawReflection, out float roughness, out vec3 retainedDiffuse, out uint status, out bool terminal) {
    history = rawReflection = vec4(0.0);
    roughness = 0.0;
    retainedDiffuse = vec3(1.0);
    status = VEILED_TRACE_CLEAR_SEGMENT;
    terminal = false;
    vec3 moments = veiledReflectionMoments(materialId, uv, lod);
    float strength = moments.x + moments.y;
    bool water = transparent && veiledWaterInterface(materialId);
    bool reflective = material.kind == 0 ? strength > 0.0 : material.coverage > 0.0;
    if (water && strength > 0.0) {
        if (dot(incident, normal) > 0.0) {
            normal = -normal;
            shadingNormal = -shadingNormal;
        }
        bool leavingWater = isEyeInWater == 1;
        float fresnel = veiledDielectricFresnel(-dot(incident, shadingNormal),
            leavingWater ? veiledWaterIor : 1.0, leavingWater ? 1.0 : veiledWaterIor);
        moments *= fresnel / strength;
        strength = fresnel;
    }
    if (!reflective || dot(incident, normal) >= 0.0) return false;
    roughness = material.kind == 0 ? moments.z / max(strength, 1e-6) : material.alpha;
    VeiledReflection reflected = veiledTraceSceneReady
        ? veiledTraceReflection(point, normal, shadingNormal, incident, moments, material, materialId, lod, reconstruct,
            directCoverage)
        : VeiledReflection(VEILED_TRACE_UNKNOWN, vec3(0.0), false, false, vec4(0.0));
    status = any(isnan(reflected.radiance)) || any(isinf(reflected.radiance)) ? VEILED_TRACE_UNKNOWN : reflected.status;
    if (!veiledReflectionComplete(status)) return true;

    if (material.kind != 0) {
        bool valid;
        vec3 direct = veiledPhysicalCelestial(material, shadingNormal, -incident, visibility, skyAccess, valid);
        retainedDiffuse = mix(vec3(1.0), veiledPhysicalDiffuse(material, shadingNormal, -incident), material.coverage);
        radiance = radiance * retainedDiffuse + material.coverage * (material.emission + localSpecular);
        if (valid) radiance += material.coverage * direct;
    }
    vec3 contribution = reflected.radiance;
    if (reconstruct) {
        bool valid = reflected.staticPath
            && (roughness >= veiledMinGgxAlpha || reflected.history.w > 0.0);
        rawReflection = vec4(contribution, float(valid));
        contribution = vec3(0.0);
    }
    if (material.kind != 0) {
        radiance += contribution;
    } else if (water && transmission.a > 0.0) {
        radiance = (1.0 - strength) * transmission.rgb + contribution;
        opacity = 1.0;
    } else if (transparent) {
        float coverage = opacity * (1.0 - strength);
        opacity = coverage + strength;
        radiance = opacity > 0.0 ? (radiance * coverage + contribution) / opacity : vec3(0.0);
    } else {
        retainedDiffuse = vec3(1.0 - strength);
        radiance = radiance * retainedDiffuse + contribution;
    }
    history = reflected.history;
    terminal = reflected.terminalApproximation;
    return true;
}

#endif
