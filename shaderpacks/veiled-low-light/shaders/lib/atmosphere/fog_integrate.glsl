#ifndef VEILED_FOG_INTEGRATE_GLSL
#define VEILED_FOG_INTEGRATE_GLSL

#include "/lib/color.glsl"
#include "/lib/atmosphere/transfer.glsl"
#include "/lib/atmosphere.glsl"
#include "/lib/atmosphere/endpoint.glsl"
#include "/lib/pipeline/coordinates.glsl"
#include "/lib/localLight.glsl"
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

FogResult integrateFog(AtmosphereEndpoint endpoint, float extinction) {
    FogResult result = clearFog();
    if (extinction <= 0.0 || isEyeInWater != 0) return result;

    vec3 direction = endpoint.directionView;
    float distanceToSurface = endpoint.distanceAlongRay;
    vec3 camera = cloudFramePointFromView(vec3(0.0));
    vec3 worldDirection = worldDirectionFromView(direction);

    result.transmittance = endpointFogTransmittance(endpoint, extinction);

    float leastDensity = fogDensityAtHeight(max(
        camera.y, camera.y + worldDirection.y * distanceToSurface
    ));
    float travelLimit = min(
        distanceToSurface, 5.5 / (extinction * leastDensity)
    );
    vec3 worldPath = worldDirection * travelLimit;
    float localExtinction = extinction * fogDensityAtHeight(camera.y);

    vec3 sky = skyIrradiance();
    float skyAccess = eyeBrightness.y > 0 ? cameraSkylight() : 0.0;
    float localAccess = eyeBrightness.x > 0 ? clamp(float(eyeBrightnessSmooth.x) / 240.0, 0.0, 1.0) : 0.0;
    bool lunar;
    vec3 skyDirection = skyLightDirection(lunar);
    vec3 worldLight = worldDirectionFromView(skyDirection);
    float towardLight = max(dot(direction, skyDirection), 0.0);
    float phase = lunar ? 0.025 + 0.72 * pow(towardLight, 15.0)
        : 0.085 + 0.47 * pow(towardLight, 9.0);
    vec3 ambient = sky * (0.120 * skyAccess);
    ambient += blockLightColor * 0.035 * pow(localAccess, 2.0);

#ifdef VEILED_CLOUD_SHADOWS
    CloudLayer clouds = cloudLayer();
#endif
    float aboveHorizon = smoothstep(0.0, 0.08, worldLight.y);
    vec3 directional = (lunar ? moonIrradiance() : sunIrradiance()) * phase * aboveHorizon;
    bool hasDirectLight = hasSkylight && directional.g > 0.0;
#ifndef VEILED_FOG_SHADOWS
    if (hasDirectLight) {
        directional *= skyAccess * skyShaftVisibility(skyDirection, endpoint.fullUv);
    }
#endif

    float remaining = 1.0;
    vec3 scattering = vec3(0.0);
    vec3 shafts = vec3(0.0);
#ifdef VEILED_FOG_SHADOWS
    if (hasDirectLight) {
        mat4 viewToShadow = shadowProjection * shadowModelView * gbufferModelViewInverse;
        vec3 shadowOrigin = viewToShadow[3].xyz;
        vec3 shadowPath = (viewToShadow * vec4(direction * travelLimit, 0.0)).xyz;
        const int shadowSamples = 32;
        float jitter = fract(52.9829189 * fract(dot(vec2(endpoint.pixel) + 0.5, vec2(0.06711056, 0.00583715))));
        float offset = mix(0.28, 0.72, jitter);
        float transmission = 1.0;
        for (int i = 0; i < shadowSamples; ++i) {
            vec2 interval = vec2(i, i + 1) / float(shadowSamples);
            interval *= interval;
            float at = mix(interval.x, interval.y, offset);
            float pathLength = fogPathLength(travelLimit * interval.y, camera.y, worldDirection.y);
            float nextTransmission = exp(-extinction * pathLength);
#ifdef VEILED_CLOUD_SHADOWS
            float lightTransmission = activeCloudTransmission(clouds, camera + worldPath * at, worldLight);
#else
            const float lightTransmission = 1.0;
#endif
            vec3 playerPosition = playerPointFromView(vec3(0.0)) + worldPath * at;
            float visibility = fogShadowVisibility(shadowOrigin + shadowPath * at, playerPosition, skyAccess);
            shafts += (transmission - nextTransmission) * directional * visibility * lightTransmission;
            transmission = nextTransmission;
        }
    }
#endif
#ifdef VEILED_FOG_SHADOWS
    const int samples = 8;
#else
    const int samples = 12;
#endif
    for (int i = 0; i < samples; ++i) {
        vec2 interval = vec2(i, i + 1) / float(samples);
        interval *= interval;
        float at = mix(interval.x, interval.y, 0.5);
        vec3 point = direction * (at * travelLimit);
        float pathLength = fogPathLength(travelLimit * interval.y, camera.y, worldDirection.y);
        float transmission = exp(-extinction * pathLength);
        float scatteredFraction = remaining - transmission;
        vec3 light = ambient;
#ifndef VEILED_FOG_SHADOWS
        if (hasDirectLight) {
#ifdef VEILED_CLOUD_SHADOWS
            float lightTransmission = activeCloudTransmission(clouds, camera + worldPath * at, worldLight);
#else
            const float lightTransmission = 1.0;
#endif
            shafts += scatteredFraction * directional * lightTransmission;
        }
#endif
        light += heldIrradiance(point) * exp(-localExtinction * length(point)) * 0.38;
#ifdef VEILED_LOCAL_FOG
#ifdef VEILED_LPV_ACTIVE
        vec4 volume = sampleLightVolume(playerPointFromView(point));
        light += volume.rgb * volume.a * 0.45;
#endif
#endif
        scattering += scatteredFraction * light;
        remaining = transmission;
    }

    result.radiance = scattering + shafts;
    result.signedShaft = luminance(shafts) * (lunar ? -1.0 : 1.0);
    return result;
}

#endif
