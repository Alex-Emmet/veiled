#include "/lib/lighting/carried.glsl"
#include "/lib/atmosphere/layers.glsl"

#ifdef VEILED_VISIBLE_CLOUDS
uniform sampler2D colortex13;
#ifdef VEILED_FOG_VOLUME_ACTIVE
uniform sampler2D colortex12;
#else
#define VEILED_GATHER_LAYERED_CLOUD
#endif
#endif
#include "/lib/atmosphere/reconstruction.glsl"

#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
/* RENDERTARGETS: 0,1,11,25 */
#elif defined(VEILED_DIRECT_LIGHT_HISTORY_ACTIVE)
/* RENDERTARGETS: 0,1,11,27 */
#elif defined(VEILED_TAA_ACTIVE)
/* RENDERTARGETS: 0,1,11 */
#else
/* RENDERTARGETS: 0,1 */
#endif
#ifdef VEILED_TAA_ACTIVE
layout(location = 2) out float reactiveOut;
uniform sampler2D colortex11;
#endif
#ifdef VEILED_CARRIED_LIGHTING_ACTIVE
layout(location = 3) out vec4 carriedLighting;
#endif
layout(location = 0) out vec4 scene;
layout(location = 1) out vec4 shaft;

uniform sampler2D colortex0;
#ifndef VEILED_FOG_VOLUME_ACTIVE
uniform sampler2D colortex14;
uniform sampler2D colortex15;
#endif

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    scene = texelFetch(colortex0, pixel, 0);
#ifdef VEILED_CARRIED_LIGHTING_ACTIVE
    carriedLighting = veiledCarriedLighting(pixel);
#endif
    shaft = vec4(0.0);
#ifdef VEILED_TAA_ACTIVE
    reactiveOut = texelFetch(colortex11, pixel, 0).r;
#endif

    AtmosphereEndpoint endpoint = atmosphereEndpoint(depthtex1, pixel);
    FogResult transfer;
    float cloudOpacity = 0.0;
    float support;
    bool reconstructed;
    uint reason;
    const uint cloudNotSampled = 5u;
    uint cloudReason = cloudNotSampled;
    bool cloudReconstructed = false;
    bool cloudFallback = false;
    bool ambientKnown = false;
#ifdef VEILED_FOG_VOLUME_ACTIVE
#ifdef VEILED_VISIBLE_CLOUDS
    vec4 cloudSample;
    float cloudDistance;
    cloudReconstructed = reconstructAtmosphere(colortex12, colortex13, endpoint, cloudSample, cloudDistance, support, cloudReason);
    CloudResult cloud = CloudResult(cloudSample.rgb, cloudSample.a, cloudDistance);
    if (cloudReconstructed && !validCloudLayer(cloud, endpoint.distanceAlongRay)) {
        cloudReason = atmosphereDepthRejected;
        cloudReconstructed = false;
    }
    cloudFallback = !cloudReconstructed;
    if (cloudFallback) cloud = integrateVisibleCloud(endpoint);
    cloudOpacity = cloud.opacity;
    JointFog fog = layeredMedium(endpoint, cloudOpacity > 0.0 ? cloud.distanceAlongRay : 0.0, reconstructed, ambientKnown, reason);
    transfer = insertRepresentativeCloud(fog, cloud);
#else
    transfer = layeredMedium(endpoint, 0.0, reconstructed, ambientKnown, reason).toEnd;
#endif
    support = reconstructed ? (ambientKnown ? 1.0 : 0.5) : 0.0;
#else
    vec4 fogSample;
    float signedShaft;
    reconstructed = reconstructAtmosphere(colortex14, colortex15, endpoint, fogSample, signedShaft, support, reason);
#ifdef VEILED_VISIBLE_CLOUDS
    // Endpoint reconstruction accepts or rejects the combined fog and cloud estimate.
    cloudReason = reason;
    cloudReconstructed = reconstructed;
    cloudFallback = !reconstructed;
#endif

    if (reconstructed) {
        cloudOpacity = fogSample.a;
        float transmittance = (1.0 - cloudOpacity) * mediumEndpointTransmittance(endpoint);
        transfer = FogResult(fogSample.rgb, transmittance, signedShaft);
    } else {
#ifdef VEILED_VISIBLE_CLOUDS
        CloudResult cloud = integrateVisibleCloud(endpoint);
        cloudOpacity = cloud.opacity;
        transfer = integrateLayeredAtmosphere(endpoint, cloud);
#else
        transfer = integrateMedium(endpoint);
#endif
    }
#endif

#ifdef VEILED_TAA_ACTIVE
    float cloudReactive = endpoint.sky && cloudOpacity > 0.0 ? 1.0 : clamp(cloudOpacity * 4.0, 0.0, 1.0);
    reactiveOut = max(reactiveOut, cloudReactive);
#ifdef VEILED_FOG_VOLUME_ACTIVE
    if (reconstructed && !ambientKnown) reactiveOut = 1.0;
#endif
    reactiveOut = max(reactiveOut, min(abs(transfer.signedShaft) * 0.05, 0.04));
#endif
#if VEILED_RENDER_DEBUG == 27
    scene.rgb = transfer.radiance;
#elif VEILED_RENDER_DEBUG == 28
    scene.rgb = atmosphereDiagnostic(reason == atmosphereAccepted && cloudReason != cloudNotSampled ? cloudReason : reason, support);
#elif VEILED_RENDER_DEBUG == 10
    scene.rgb = vec3(float(!reconstructed), support, reconstructed ? cloudOpacity : 0.0);
#elif VEILED_RENDER_DEBUG == 34
    // Red stores five flags in eight equal byte increments. Green and blue store the fog and cloud codes.
    uint flags = (reconstructed ? 1u : 2u) | (reconstructed && ambientKnown ? 4u : 0u)
        | (cloudReconstructed ? 8u : 0u) | (cloudFallback ? 16u : 0u);
    scene.rgb = vec3(float(flags) * (8.0 / 255.0), float(reason) * 0.2, float(cloudReason) * 0.2);
#elif !defined(VEILED_SURFACE_DEBUG) && !defined(VEILED_LIGHTING_DEBUG)
    scene.rgb = applyAtmosphere(transfer, scene.rgb);
#ifdef VEILED_CARRIED_LIGHTING_ACTIVE
    carriedLighting.rgb *= transfer.transmittance;
#endif
    shaft.r = transfer.signedShaft;
#endif
}
