#include "/lib/atmosphere/layers.glsl"

#ifdef VEILED_VISIBLE_CLOUDS
#define VEILED_GATHER_LAYERED_CLOUD
uniform sampler2D colortex13;
#endif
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
    float support;
    bool reconstructed = reconstructAtmosphere(colortex14, colortex15, endpoint, fogSample, signedShaft, support);

    FogResult transfer;
    float cloudOpacity = 0.0;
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

#ifdef VEILED_TAA_ACTIVE
    float cloudReactive = endpoint.sky && cloudOpacity > 0.0 ? 1.0 : clamp(cloudOpacity * 4.0, 0.0, 1.0);
    reactiveOut = max(reactiveOut, cloudReactive);
    reactiveOut = max(reactiveOut, min(abs(transfer.signedShaft) * 0.05, 0.04));
#endif
#if VEILED_RENDER_DEBUG == 27
    scene.rgb = transfer.radiance;
#elif VEILED_RENDER_DEBUG == 28
    scene.rgb = vec3(1.0 - support, support, float(!reconstructed));
#elif VEILED_RENDER_DEBUG == 10
    scene.rgb = vec3(float(!reconstructed), support, reconstructed ? cloudOpacity : 0.0);
#elif !defined(VEILED_SURFACE_DEBUG) && !defined(VEILED_LIGHTING_DEBUG)
    scene.rgb = applyAtmosphere(transfer, scene.rgb);
    shaft.r = transfer.signedShaft;
#endif
}
