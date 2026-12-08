#ifndef VEILED_CLOUDS_GLSL
#define VEILED_CLOUDS_GLSL

#include "/lib/atmosphere.glsl"
#include "/lib/cloud/source.glsl"
#include "/lib/cloud/shapeField.glsl"

uniform float cloudHeight;
uniform float veiledCloudScale;

#include "/lib/cloud/constants.glsl"

struct CloudLayer {
    float density;
    float base;
    float thickness;
    vec2 offset;
    vec2 period;
};

int cloudWrappedIndex(int index, int period) {
    uint magnitude = index < 0 ? uint(-(index + 1)) + 1u : uint(index);
    uint remainder = magnitude % uint(period);
    return index < 0 && remainder != 0u ? period - int(remainder) : int(remainder);
}

const float cloudDriftPerTick = 0.03;

float cloudDrift(int period, int day, int time) {
    return float((uint(cloudWrappedIndex(day, period)) * 720u) % uint(period)) + float(time) * cloudDriftPerTick;
}

CloudLayer cloudLayer() {
    float density = veiledAtmosphere.y > 0.0 ? veiledAtmosphere.y - 1.0 : 0.65;
    density = dailyDensity(density, 0.085, 0x97a3fb2fu);
    if (cloudPresentationMultiplier() <= 0.0 || !hasSkylight || isnan(cloudHeight)) density = 0.0;

    float scale = veiledCloudScale > 0.0 ? veiledCloudScale : 1.0;
    ivec2 textureExtent = textureSize(colortex7, 0);
    ivec2 period = max(ivec2(1), ivec2(round(vec2(textureExtent) * (12.0 * scale))));
    vec2 offset = vec2(cloudWrappedIndex(cameraPositionInt.x, period.x), cloudWrappedIndex(cameraPositionInt.z, period.y))
        + cameraPositionFract.xz;
    float drift = cloudDrift(period.x, worldDay, worldTime);
    offset += vec2(drift, 3.96);
    return CloudLayer(density, cloudHeight - 5.0 * scale, 14.0 * scale,
        offset, vec2(period));
}

float cloudDirectionalY(float y) {
    return y < 0.0 ? min(y, -0.00001) : max(y, 0.00001);
}

float cloudOpticalDepth(float shape, float density) {
    return -log(max(1.0 - shape * density, 0.003));
}

float cloudDepthAt(CloudLayer layer, vec2 position) {
    return cloudOpticalDepth(
        sampleCloudField(colortex10, position, layer.period),
        layer.density
    );
}

#ifdef VEILED_VOLUMETRIC_CLOUDS
vec2 cloudInterval(CloudLayer layer, vec3 origin, vec3 direction, float limit) {
    vec2 bounds = (vec2(layer.base, layer.base + layer.thickness) - origin.y)
        / cloudDirectionalY(direction.y);
    return vec2(max(0.0, min(bounds.x, bounds.y)), min(limit, max(bounds.x, bounds.y)));
}

float cloudVolumeDepth(
    CloudLayer layer,
    vec3 point,
    float stepLength
) {
    float shape = sampleCloudField(colortex10, point.xz, layer.period);
    float height = (point.y - layer.base) / layer.thickness;
    float outer =
        abs(height * 2.0 - 1.0) / mix(0.48, 1.0, shape);
    float profile = 1.0 - smoothstep(0.12, 1.0, outer);

    return cloudOpticalDepth(shape, layer.density)
        * (3.0 * profile * stepLength / layer.thickness);
}
#endif

float cloudLightTransmission(CloudLayer layer, vec3 origin, vec3 direction, float limit) {
    if (layer.density <= 0.0) return 1.0;

#ifdef VEILED_VOLUMETRIC_CLOUDS
    vec2 interval = cloudInterval(layer, origin, direction, limit);
    if (interval.x >= interval.y) return 1.0;

    const int steps = 6;
    float stepLength = (interval.y - interval.x) / float(steps);
    float opticalDepth = 0.0;
    for (int i = 0; i < steps; ++i) {
        float at = interval.x + (float(i) + 0.5) * stepLength;
        opticalDepth += cloudVolumeDepth(layer, origin + direction * at, stepLength);
        if (opticalDepth >= 8.0) break;
    }
    return exp(-opticalDepth);
#else
    float at = (layer.base + 0.5 * layer.thickness - origin.y) / cloudDirectionalY(direction.y);
    if (at < 0.0 || at > limit) return 1.0;

    float opticalDepth = cloudDepthAt(layer, origin.xz + direction.xz * at);
    return exp(-1.7 * opticalDepth / max(abs(direction.y), 0.46));
#endif
}

struct CloudResult {
    vec3 premultiplied;
    float opacity;
    float distanceAlongRay;
};

CloudResult clearCloud() {
    return CloudResult(vec3(0.0), 0.0, 0.0);
}

CloudResult visibleCloud(CloudLayer layer, vec3 origin, vec3 direction, float limit, vec3 lightDirection, vec3 directLight) {
    if (layer.density <= 0.0) return clearCloud();

    origin.xz += layer.offset;
    float distanceLimit = min(limit, 800.0);
#ifdef VEILED_VOLUMETRIC_CLOUDS
    vec2 interval = cloudInterval(layer, origin, direction, distanceLimit);
    if (interval.x >= interval.y) return clearCloud();

    float span = interval.y - interval.x;
    const int maxSteps = 56;
    float stepLength = clamp(layer.thickness * 0.18, span / float(maxSteps), span / 16.0);
    float transmission = 1.0;
    float depthSum = 0.0;
    float depthSquaredSum = 0.0;
    for (int i = 0; i < maxSteps; ++i) {
        float start = interval.x + float(i) * stepLength;
        float lengthInCloud = min(stepLength, interval.y - start);
        if (lengthInCloud <= 0.0) break;

        float at = start + 0.5 * lengthInCloud;
        float segment = exp(-cloudVolumeDepth(layer, origin + direction * at, lengthInCloud));
        float weight = transmission * (1.0 - segment);
        float depth = at - interval.x;
        depthSum += weight * depth;
        depthSquaredSum += weight * depth * depth;
        transmission *= segment;
        if (transmission < 0.003) break;
    }
    float opacity = 1.0 - transmission;
    if (opacity <= 0.0001) return clearCloud();

    float mean = depthSum / opacity;
    float distance = interval.x + mean;
    vec3 point = origin + direction * distance;
    float light = 0.0;
    if (directLight.g > 0.0 && lightDirection.y > 0.0) {
        light = cloudLightTransmission(layer, point, lightDirection, cloudTraceLimit);
        float spread = sqrt(max(0.0, depthSquaredSum / opacity - mean * mean));
        float blend = smoothstep(0.5 * stepLength, 1.75 * stepLength, spread);
        if (blend > 0.0) {
            float nearDepth = max(interval.x, distance - spread);
            float farDepth = min(interval.y, distance + spread);
            float nearLight = cloudLightTransmission(layer, origin + direction * nearDepth, lightDirection, cloudTraceLimit);
            float farLight = cloudLightTransmission(layer, origin + direction * farDepth, lightDirection, cloudTraceLimit);
            light = mix(light, 0.25 * (nearLight + farLight) + 0.5 * light, blend);
        }
    }
#else
    float distance = (layer.base + 0.5 * layer.thickness - origin.y) / cloudDirectionalY(direction.y);
    if (distance <= 0.0 || distance >= distanceLimit) return clearCloud();

    vec3 point = origin + direction * distance;
    float opticalDepth = cloudDepthAt(layer, point.xz);
    float opacity = 1.0 - exp(
        -1.7 * opticalDepth / max(abs(direction.y), 0.46)
    );
    float light = exp(-0.85 * opticalDepth);
#endif

    float forward = pow(max(dot(direction, lightDirection), 0.0), 18.0);
    float direct = light * smoothstep(0.0, 0.15, lightDirection.y) * (1.0 - 0.85 * rainStrength);
    float height = clamp((point.y - layer.base) / layer.thickness, 0.0, 1.0);
    float ambient = mix(0.38, 0.63, height);
    vec3 radiance = skyIrradiance() * ambient + directLight * direct * (0.20 + 0.64 * forward);
    opacity = clamp(opacity * cloudPresentationMultiplier() * (1.0 - smoothstep(310.0, 800.0, distance)), 0.0, 1.0);
    return CloudResult(radiance * opacity, opacity, distance);
}

#endif
