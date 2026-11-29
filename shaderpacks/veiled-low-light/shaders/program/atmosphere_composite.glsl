#include "/lib/atmosphere/layers.glsl"
#include "/lib/atmosphere/reconstruction.glsl"

#ifdef VEILED_TAA_ACTIVE
/* RENDERTARGETS: 0,1,11 */
layout(location = 2) out float reactiveOut;
uniform sampler2D colortex11;
#else
/* RENDERTARGETS: 0,1 */
#endif
layout(location = 0) out vec4 scene;
layout(location = 1) out vec4 shaft;

uniform sampler2D colortex0;
uniform sampler2D colortex14;
uniform sampler2D colortex15;
#ifdef VEILED_VISIBLE_CLOUDS
uniform sampler2D colortex12;
uniform sampler2D colortex13;
#endif

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    scene = texelFetch(colortex0, pixel, 0);
    shaft = vec4(0.0);
#ifdef VEILED_TAA_ACTIVE
    reactiveOut = texelFetch(colortex11, pixel, 0).r;
#endif

    AtmosphereEndpoint endpoint = atmosphereEndpoint(depthtex1, pixel);
    vec4 fogSample;
    float signedShaft;
    bool fogReconstructed = reconstructAtmosphere(
        colortex14, colortex15, pixel, endpoint.guide, fogSample, signedShaft
    );
    FogResult transfer = fogReconstructed
        ? FogResult(fogSample.rgb, mediumEndpointTransmittance(endpoint), signedShaft)
        : integrateMedium(endpoint);

#ifdef VEILED_VISIBLE_CLOUDS
    vec4 cloudSample;
    float distanceMoment;
    bool cloudReconstructed = reconstructAtmosphere(
        colortex12, colortex13, pixel, endpoint.guide, cloudSample, distanceMoment
    );
    float distance = cloudSample.a > 0.0 ? distanceMoment / cloudSample.a : 0.0;
    cloudReconstructed = cloudReconstructed && !isnan(distance) && !isinf(distance)
        && distance >= 0.0 && distance <= endpoint.distanceAlongRay;
    CloudResult cloud = cloudReconstructed
        ? CloudResult(cloudSample.rgb, cloudSample.a, distance)
        : integrateVisibleCloud(endpoint);
    transfer = insertRepresentativeCloud(endpoint, transfer, cloud);
#ifdef VEILED_TAA_ACTIVE
    reactiveOut = max(reactiveOut, clamp(cloud.opacity * 4.0, 0.0, 1.0));
#endif
#endif

#ifdef VEILED_TAA_ACTIVE
    reactiveOut = max(reactiveOut, min(abs(transfer.signedShaft) * 0.05, 0.04));
#endif
#if VEILED_RENDER_DEBUG == 10
#ifdef VEILED_VISIBLE_CLOUDS
    if (!cloudReconstructed) scene.r = max(scene.r, 1.0);
#endif
    if (!fogReconstructed) scene.g = max(scene.g, 1.0);
#elif !defined(VEILED_SURFACE_DEBUG)
    scene.rgb = applyAtmosphere(transfer, scene.rgb);
    shaft.r = transfer.signedShaft;
#endif
}
