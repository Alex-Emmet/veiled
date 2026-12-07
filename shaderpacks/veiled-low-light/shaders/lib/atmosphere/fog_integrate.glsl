#ifndef VEILED_FOG_INTEGRATE_GLSL
#define VEILED_FOG_INTEGRATE_GLSL

#include "/lib/color.glsl"
#include "/lib/atmosphere/transfer.glsl"
#include "/lib/atmosphere.glsl"
#include "/lib/atmosphere/endpoint.glsl"
#include "/lib/pipeline/coordinates.glsl"
#include "/lib/localLight.glsl"
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#include "/lib/lpv/direct_status.glsl"
#include "/lib/scene/light_levels.glsl"
#endif
uniform ivec2 eyeBrightness;
#ifdef VEILED_CLOUD_SHADOWS
#include "/lib/cloudShadow.glsl"
#endif

#ifdef VEILED_FOG_SHADOWS
#include "/lib/shadow/filter.glsl"
#endif
#ifdef VEILED_LOCAL_FOG
#ifdef VEILED_LPV_ACTIVE
#include "/lib/lpv/sample.glsl"
#endif
#endif

#ifndef VEILED_FOG_SHADOWS
float skyShaftVisibility(vec3 lightDirection, vec2 fullUv) {
    vec4 projected = gbufferProjection * vec4(lightDirection, 0.0);
    if (projected.w <= 0.0) return 1.0;

    vec2 source = projected.xy / projected.w * 0.5 + 0.5 + taaCurrentJitterUv();
    vec2 overshoot = max(max(-source, source - 1.0), vec2(0.0));
    float screenWeight = 1.0 - smoothstep(0.0, 0.20, max(overshoot.x, overshoot.y));
    if (screenWeight <= 0.0) return 1.0;

    float visible = 0.0;
    float weights = 0.0;
    for (int i = 0; i < 24; ++i) {
        float towardSource = (float(i) + 0.5) / 24.0;
        vec2 coord = mix(fullUv, source, towardSource);
#ifdef VEILED_LAYERED_ATMOSPHERE_ACTIVE
        float skyDepth = textureLod(depthtex1, clamp(coord, 0.0, 1.0), 0.0).r;
#else
        float skyDepth = textureLod(depthtex2, clamp(coord, 0.0, 1.0), 0.0).r;
#endif
        float weight = 1.0 - 0.45 * towardSource;
        float outside = max(max(-coord.x, coord.x - 1.0), max(-coord.y, coord.y - 1.0));
        float sky = mix(float(skyDepth >= 1.0), 1.0, smoothstep(0.0, 0.045, outside));
        visible += sky * weight;
        weights += weight;
    }
    return mix(1.0, mix(0.22, 1.0, visible / weights), screenWeight);
}

#endif

float endpointFogTransmittance(
    AtmosphereEndpoint endpoint,
    float extinction
) {
    if (extinction <= 0.0 || isEyeInWater != 0) return 1.0;

    vec3 origin = cloudFramePointFromView(vec3(0.0));
    vec3 direction = worldDirectionFromView(endpoint.directionView);

    return exp(-extinction * fogPathLength(
        endpoint.distanceAlongRay,
        origin.y,
        direction.y
    ));
}

struct FogRay {
    vec3 direction;
    vec3 camera;
    vec3 worldDirection;
    vec3 playerOrigin;
    vec3 sky;
    vec2 access;
    vec3 worldLight;
    vec3 directional;
    float extinctionAtCamera;
    bool lunar;
    bool hasDirectLight;
    bool hasLocalLight;
#ifdef VEILED_CLOUD_SHADOWS
    CloudLayer clouds;
#endif
#ifdef VEILED_FOG_SHADOWS
    vec3 shadowOrigin;
    vec3 shadowDirection;
#endif
};

FogRay describeFogRay(AtmosphereEndpoint endpoint, float extinction) {
    FogRay ray;
    ray.direction = endpoint.directionView;
    ray.worldDirection = worldDirectionFromView(ray.direction);
    ray.camera = cloudFramePointFromView(vec3(0.0));
    ray.playerOrigin = playerPointFromView(vec3(0.0));
    ray.extinctionAtCamera = extinction * fogDensityAtHeight(ray.camera.y);
    ray.sky = skyIrradiance();
    ray.access.y = eyeBrightness.y > 0 ? cameraSkylight() : 0.0;
    ray.access.x = eyeBrightness.x > 0 ? clamp(float(eyeBrightnessSmooth.x) / 240.0, 0.0, 1.0) : 0.0;
    vec3 light = skyLightDirection(ray.lunar);
    ray.worldLight = worldDirectionFromView(light);
    float towardLight = max(dot(ray.direction, light), 0.0);
    float phase = ray.lunar ? 0.025 + 0.72 * pow(towardLight, 15.0) : 0.085 + 0.47 * pow(towardLight, 9.0);
    float aboveHorizon = smoothstep(0.0, 0.08, ray.worldLight.y);
    ray.directional = (ray.lunar ? moonIrradiance() : sunIrradiance(worldDirectionFromView(sunPosition).y))
        * phase * aboveHorizon;
    ray.hasDirectLight = hasSkylight && ray.directional.g > 0.0;
#ifdef VEILED_FOG_SHADOWS
    if (ray.hasDirectLight) {
        mat4 viewToShadow = shadowProjection * shadowModelView * gbufferModelViewInverse;
        ray.shadowOrigin = viewToShadow[3].xyz;
        ray.shadowDirection = (viewToShadow * vec4(ray.direction, 0.0)).xyz;
    }
#else
    if (ray.hasDirectLight) ray.directional *= ray.access.y * skyShaftVisibility(light, endpoint.fullUv);
#endif
#ifdef VEILED_CLOUD_SHADOWS
    ray.clouds = cloudLayer();
#endif
#if defined(VEILED_LOCAL_FOG) && defined(VEILED_LPV_ACTIVE)
    ray.hasLocalLight = true;
#else
    ray.hasLocalLight = firstPersonCamera && !isSpectator
        && ((heldItemId == 10001 || heldBlockLightValue > 0) && allowsHeldLight(heldItemId, 1)
            || (heldItemId2 == 10001 || heldBlockLightValue2 > 0) && allowsHeldLight(heldItemId2, 2));
#endif
    return ray;
}

vec3 fogAmbient(FogRay ray, vec2 levels) {
    return ray.sky * (0.120 * levels.y) + blockLightColor * (0.035 * levels.x * levels.x);
}

bool fogSpatialLevels(FogRay ray, float distance, out vec2 levels) {
    levels = ray.access;
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (!opticalBaselineDescriptorMatches()) return false;
    vec3 position = lpvPosition(ray.playerOrigin + ray.worldDirection * distance);
    if (!opticalCellKnown(ivec3(floor(position)))) return false;

    // Filtering cell centres keeps per-block light steps from showing as cubes in the medium.
#ifdef VEILED_TAA_ACTIVE
    // One randomly offset tap per frame averages to trilinear filtering under temporal resolve.
    uvec3 bits = floatBitsToUint(vec3(ray.worldDirection.xy, distance));
    uint hash = (bits.x * 0x9e3779b9u) ^ (bits.y * 0x85ebca6bu) ^ (bits.z * 0xc2b2ae35u) ^ uint(frameCounter) * 0x27d4eb2fu;
    hash ^= hash >> 15u;
    hash *= 0x2c1b3c6du;
    hash ^= hash >> 12u;
    ivec3 cell = ivec3(floor(position + vec3(uvec3(hash, hash >> 10u, hash >> 20u) & 1023u) / 1024.0 - 0.5));
    levels = veiledSceneLightLevels(opticalSceneCell(opticalCellKnown(cell) ? cell : ivec3(floor(position))));
#else
    vec3 lower = floor(position - 0.5);
    vec3 fraction = position - 0.5 - lower;
    vec2 sum = vec2(0.0);
    float weights = 0.0;
    for (int corner = 0; corner < 8; ++corner) {
        ivec3 offset = ivec3(corner & 1, (corner >> 1) & 1, corner >> 2);
        ivec3 cell = ivec3(lower) + offset;
        vec3 tap = mix(1.0 - fraction, fraction, vec3(offset));
        float weight = tap.x * tap.y * tap.z;
        if (weight <= 0.0 || !opticalCellKnown(cell)) continue;
        sum += weight * veiledSceneLightLevels(opticalSceneCell(cell));
        weights += weight;
    }
    levels = sum / weights;
#endif
#endif
    return true;
}

vec3 fogDirectAt(FogRay ray, float distance) {
    vec3 source = ray.directional;
#ifdef VEILED_CLOUD_SHADOWS
    source *= activeCloudTransmission(ray.clouds, ray.camera + ray.worldDirection * distance, ray.worldLight);
#endif
#ifdef VEILED_FOG_SHADOWS
    vec3 playerPosition = ray.playerOrigin + ray.worldDirection * distance;
    source *= fogShadowVisibility(ray.shadowOrigin + ray.shadowDirection * distance, playerPosition, ray.access.y);
#endif
    return source;
}

vec3 fogLocalAt(FogRay ray, float distance) {
    vec3 point = ray.direction * distance;
    vec3 source = heldIrradiance(point) * exp(-ray.extinctionAtCamera * distance) * 0.38;
#if defined(VEILED_LOCAL_FOG) && defined(VEILED_LPV_ACTIVE)
    vec4 volume = sampleLightVolume(playerPointFromView(point));
    source += volume.rgb * volume.a * 0.45;
#endif
    return source;
}

float fogOpticalDepth(FogRay ray, float extinction, float distance) {
    return extinction * fogPathLength(distance, ray.camera.y, ray.worldDirection.y);
}

float fogTravelLimit(FogRay ray, float extinction, float distanceToSurface) {
    float leastDensity = fogDensityAtHeight(max(ray.camera.y, ray.camera.y + ray.worldDirection.y * distanceToSurface));
    return min(distanceToSurface, 5.5 / (extinction * leastDensity));
}

JointFog integrateFog(AtmosphereEndpoint endpoint, float extinction, float cloudDistance) {
    FogResult result = clearFog();
    FogResult prefix = clearFog();
    if (extinction <= 0.0 || isEyeInWater != 0) return JointFog(prefix, result);

    FogRay ray = describeFogRay(endpoint, extinction);
    float distanceToSurface = endpoint.distanceAlongRay;
    float endTau = fogOpticalDepth(ray, extinction, distanceToSurface);
    float cloudTau = fogOpticalDepth(ray, extinction, cloudDistance);
    result.transmittance = exp(-endTau);
    prefix.transmittance = exp(-cloudTau);
    float travelLimit = fogTravelLimit(ray, extinction, distanceToSurface);
    vec3 ambient = fogAmbient(ray, ray.access);

    float remaining = 1.0;
    float endAbsorption = absorbedFraction(endTau);
    float cloudAbsorption = absorbedFraction(cloudTau);
    vec3 scattering = ambient * endAbsorption;
    vec3 prefixScattering = ambient * cloudAbsorption;
#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (opticalBaselineDescriptorMatches()) {
        const int ambientSamples = 12;
        float transmission = 1.0;
        for (int i = 0; i < ambientSamples; ++i) {
            vec2 interval = vec2(i, i + 1) / float(ambientSamples);
            interval *= interval;
            float distance = distanceToSurface * (interval.x + interval.y) * 0.5;
            float nextTransmission = exp(-fogOpticalDepth(ray, extinction, distanceToSurface * interval.y));
            vec2 levels;
            if (fogSpatialLevels(ray, distance, levels)) {
                vec3 change = fogAmbient(ray, levels) - ambient;
                scattering += (transmission - nextTransmission) * change;
                prefixScattering += max(transmission - max(nextTransmission, prefix.transmittance), 0.0) * change;
            }
            transmission = nextTransmission;
        }
    }
#endif
    vec3 shafts = vec3(0.0);
    vec3 prefixShafts = vec3(0.0);
#ifdef VEILED_FOG_SHADOWS
    if (ray.hasDirectLight) {
        const int shadowSamples = 32;
        float jitter = fract(52.9829189 * fract(dot(vec2(endpoint.pixel) + 0.5, vec2(0.06711056, 0.00583715))));
        float offset = mix(0.28, 0.72, jitter);
        float transmission = 1.0;
        for (int i = 0; i < shadowSamples; ++i) {
            vec2 interval = vec2(i, i + 1) / float(shadowSamples);
            interval *= interval;
            float at = mix(interval.x, interval.y, offset);
            float nextTransmission = exp(-fogOpticalDepth(ray, extinction, travelLimit * interval.y));
            vec3 source = fogDirectAt(ray, travelLimit * at);
            shafts += (transmission - nextTransmission) * source;
            prefixShafts += max(transmission - max(nextTransmission, prefix.transmittance), 0.0) * source;
            transmission = nextTransmission;
        }
    }
#elif !defined(VEILED_CLOUD_SHADOWS)
    if (ray.hasDirectLight) {
        shafts = ray.directional * endAbsorption;
        prefixShafts = ray.directional * cloudAbsorption;
    }
#endif
    bool march = ray.hasLocalLight;
#if !defined(VEILED_FOG_SHADOWS) && defined(VEILED_CLOUD_SHADOWS)
    march = march || ray.hasDirectLight;
#endif
#ifdef VEILED_FOG_SHADOWS
    const int samples = 8;
#else
    const int samples = 12;
#endif
    for (int i = 0; march && i < samples; ++i) {
        vec2 interval = vec2(i, i + 1) / float(samples);
        interval *= interval;
        float at = mix(interval.x, interval.y, 0.5);
        float distance = at * travelLimit;
        float transmission = exp(-fogOpticalDepth(ray, extinction, travelLimit * interval.y));
        float scatteredFraction = remaining - transmission;
        float prefixFraction = max(remaining - max(transmission, prefix.transmittance), 0.0);
#if !defined(VEILED_FOG_SHADOWS) && defined(VEILED_CLOUD_SHADOWS)
        if (ray.hasDirectLight) {
            vec3 source = fogDirectAt(ray, distance);
            shafts += scatteredFraction * source;
            prefixShafts += prefixFraction * source;
        }
#endif
        vec3 light = ray.hasLocalLight ? fogLocalAt(ray, distance) : vec3(0.0);
        scattering += scatteredFraction * light;
        prefixScattering += prefixFraction * light;
        remaining = transmission;
    }

    result.radiance = scattering + shafts;
    float shaftSign = ray.lunar ? -1.0 : 1.0;
    result.signedShaft = luminance(shafts) * shaftSign;
    prefix.radiance = prefixScattering + prefixShafts;
    prefix.signedShaft = luminance(prefixShafts) * shaftSign;
    return JointFog(prefix, result);
}

FogResult integrateFog(AtmosphereEndpoint endpoint, float extinction) {
    return integrateFog(endpoint, extinction, 0.0).toEnd;
}

#endif
