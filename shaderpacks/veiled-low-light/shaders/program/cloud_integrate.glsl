#include "/lib/atmosphere/cloud_integrate.glsl"

/* RENDERTARGETS: 12,13 */
layout(location = 0) out vec4 cloudContribution;
layout(location = 1) out vec4 cloudGuide;

// Other samplers/uniforms come from their guarded helper owners.
uniform sampler2D colortex12;

#ifdef VEILED_TAA_ACTIVE
uniform sampler2D colortex13;
#include "/lib/temporal/validation.glsl"
#include "/lib/temporal/reprojection.glsl"
#include "/lib/cloud/generation.glsl"

CloudResult accumulateCloud(AtmosphereEndpoint endpoint, CloudResult cloud, ivec2 extent) {
    if (!endpoint.sky || cloud.opacity <= 0.0 || veiledCameraDelta.w != 1.0
            || any(notEqual(textureSize(colortex13, 0), extent))) return cloud;

    vec2 oldJitter;
    if (!taaPreviousDescriptor(textureSize(ATMOSPHERE_DEPTH, 0), oldJitter)) return cloud;
    vec4 previous = texelFetch(colortex16, ivec2(2, 0), 0);
    if (!finiteVector(previous) || any(notEqual(previous.xy, veiledCloudShapeEpoch))
            || abs(previous.z) > float(cloudExactDay) || previous.w < 0.0 || previous.w >= 24000.0
            || !cloudHistoryClockValid(worldDay, worldTime)) return cloud;

    int elapsedDays = worldDay - int(previous.z);
    if (elapsedDays < 0 || elapsedDays > 1) return cloud;
    int elapsedTicks = elapsedDays * 24000 + worldTime - int(previous.w);
    float drift = float(elapsedTicks) * cloudDriftPerTick;
    if (elapsedTicks < 0 || drift > 1.0) return cloud;

    CloudLayer layer = cloudLayer();
    vec3 position = playerPointFromView(endpoint.directionView * cloud.distanceAlongRay) + veiledCameraDelta.xyz;
    position.x += drift;
    vec4 oldView = gbufferPreviousModelView * vec4(position, 1.0);
    vec2 previousUv;
    if (!historyUv(gbufferPreviousProjection * oldView, oldJitter, previousUv)) return cloud;

    ivec2 oldPixel = ivec2(previousUv * vec2(extent));
    vec4 guide = texelFetch(colortex13, oldPixel, 0);
    vec4 value = texelFetch(colortex12, oldPixel, 0);
    float previousDistance = length(oldView.xyz);
    float depthTolerance = max(0.5 * layer.thickness, 0.04 * previousDistance);
    if (!finiteVector(guide) || !finiteVector(value) || guide.w < 0.5 || guide.y != 1.0
            || abs(guide.z - previousDistance) > depthTolerance
            || value.a <= 0.0 || value.a > 1.0) return cloud;

    float opacityAgreement = 1.0 - smoothstep(0.05, 0.15, abs(cloud.opacity - value.a));
    float brightnessDifference = length(cloud.premultiplied - value.rgb)
        / max(0.002, max(length(cloud.premultiplied), length(value.rgb)));
    float lightAgreement = 1.0 - smoothstep(0.15, 0.5, brightnessDifference);
    float historyWeight = 0.45 * opacityAgreement * lightAgreement;
    return CloudResult(mix(cloud.premultiplied, value.rgb, historyWeight),
        mix(cloud.opacity, value.a, historyWeight), cloud.distanceAlongRay);
}
#endif

void main() {
    ivec2 fullPixel;
    ivec2 extent = textureSize(colortex12, 0);
    if (!selectedFullPixel(gl_FragCoord.xy, extent, fullPixel)) {
        cloudContribution = vec4(0.0);
        cloudGuide = vec4(0.0);
        return;
    }
    AtmosphereEndpoint endpoint = atmosphereEndpoint(ATMOSPHERE_DEPTH, fullPixel);

    CloudResult cloud = integrateVisibleCloud(endpoint);
#ifdef VEILED_TAA_ACTIVE
    cloud = accumulateCloud(endpoint, cloud, extent);
#endif
    cloudContribution = vec4(cloud.premultiplied, cloud.opacity);
    cloudGuide = vec4(endpoint.guide, cloud.distanceAlongRay, 1.0);
}
