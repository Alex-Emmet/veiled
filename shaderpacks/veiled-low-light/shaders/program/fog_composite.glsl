#include "/lib/lighting/carried.glsl"
#include "/lib/atmosphere/fog_integrate.glsl"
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
uniform sampler2D colortex14;
uniform sampler2D colortex15;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    scene = texelFetch(colortex0, pixel, 0);
#ifdef VEILED_CARRIED_LIGHTING_ACTIVE
    carriedLighting = veiledCarriedLighting(pixel);
#endif
#ifdef VEILED_TAA_ACTIVE
    reactiveOut = texelFetch(colortex11, pixel, 0).r;
#endif

    // The post-fog alpha contract is signed shaft luminance.
    scene.a = 0.0;

    float extinction = fogExtinction();
    if (extinction <= 0.0 || isEyeInWater != 0) return;

    AtmosphereEndpoint endpoint = atmosphereEndpoint(ATMOSPHERE_DEPTH, pixel);
    vec4 fog;
    float signedShaft;
    float support;
    uint reason;

    bool reconstructed = reconstructAtmosphere(
        colortex14, colortex15,
        endpoint,
        fog, signedShaft, support, reason
    );

    float transmittance;
    if (reconstructed) {
        transmittance = endpointFogTransmittance(endpoint, extinction);
    } else {
        FogResult exact = integrateFog(endpoint, extinction);
        fog = vec4(exact.radiance, exact.transmittance);
        signedShaft = exact.signedShaft;
        transmittance = exact.transmittance;
    }

#ifdef VEILED_TAA_ACTIVE
    reactiveOut = max(reactiveOut, min(abs(signedShaft) * 0.05, 0.04));
#endif
#if VEILED_RENDER_DEBUG == 27
    scene.rgb = fog.rgb;
    return;
#elif VEILED_RENDER_DEBUG == 28
    scene.rgb = atmosphereDiagnostic(reason, support);
    return;
#elif VEILED_RENDER_DEBUG == 10
    scene.rgb = max(scene.rgb, reconstructed ? vec3(0.0) : vec3(0.0, 1.0, 0.0));
    return;
#elif defined(VEILED_SURFACE_DEBUG) || defined(VEILED_LIGHTING_DEBUG)
    return;
#endif
    scene.rgb = scene.rgb * transmittance + fog.rgb;
#ifdef VEILED_CARRIED_LIGHTING_ACTIVE
    carriedLighting.rgb *= transmittance;
#endif
    scene.a = signedShaft;
}
