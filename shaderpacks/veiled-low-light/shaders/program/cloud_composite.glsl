#include "/lib/lighting/carried.glsl"
#include "/lib/atmosphere/cloud_integrate.glsl"
#include "/lib/atmosphere/reconstruction.glsl"

#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
/* RENDERTARGETS: 0,11,25 */
#elif defined(VEILED_DIRECT_LIGHT_HISTORY_ACTIVE)
/* RENDERTARGETS: 0,11,27 */
#elif defined(VEILED_TAA_ACTIVE)
/* RENDERTARGETS: 0,11 */
#else
/* RENDERTARGETS: 0 */
#endif
#ifdef VEILED_TAA_ACTIVE
layout(location = 1) out float reactiveOut;
uniform sampler2D colortex11;
#endif
#ifdef VEILED_CARRIED_LIGHTING_ACTIVE
layout(location = 2) out vec4 carriedLighting;
#endif
layout(location = 0) out vec4 scene;

uniform sampler2D colortex0;
uniform sampler2D colortex12;
uniform sampler2D colortex13;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    scene = texelFetch(colortex0, pixel, 0);
#ifdef VEILED_CARRIED_LIGHTING_ACTIVE
    carriedLighting = veiledCarriedLighting(pixel);
#endif
#ifdef VEILED_TAA_ACTIVE
    reactiveOut = texelFetch(colortex11, pixel, 0).r;
#endif
    AtmosphereEndpoint endpoint = atmosphereEndpoint(ATMOSPHERE_DEPTH, pixel);

    vec4 cloud;
    float unusedCloudDistance;
    float support;
    uint reason;
    bool reconstructed = reconstructAtmosphere(
        colortex12, colortex13,
        endpoint,
        cloud, unusedCloudDistance, support, reason
    );

    if (!reconstructed) {
        CloudResult exact = integrateVisibleCloud(endpoint);
        cloud = vec4(exact.premultiplied, exact.opacity);
    }

#ifdef VEILED_TAA_ACTIVE
    float cloudReactive = endpoint.sky && cloud.a > 0.0 ? 1.0 : clamp(cloud.a * 4.0, 0.0, 1.0);
    reactiveOut = max(reactiveOut, cloudReactive);
#endif
#if VEILED_RENDER_DEBUG == 28
    scene.rgb = atmosphereDiagnostic(reason, support);
    return;
#elif VEILED_RENDER_DEBUG == 10
    scene.rgb = max(scene.rgb, reconstructed ? vec3(0.0) : vec3(1.0, 0.0, 0.0));
    return;
#elif defined(VEILED_SURFACE_DEBUG) || defined(VEILED_LIGHTING_DEBUG)
    return;
#endif
    scene.rgb = scene.rgb * (1.0 - cloud.a) + cloud.rgb;
#ifdef VEILED_CARRIED_LIGHTING_ACTIVE
    carriedLighting.rgb *= 1.0 - cloud.a;
#endif
}
