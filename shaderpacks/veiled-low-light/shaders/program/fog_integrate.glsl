#ifdef VEILED_LAYERED_ATMOSPHERE_ACTIVE
#include "/lib/atmosphere/medium.glsl"
#else
#include "/lib/atmosphere/fog_integrate.glsl"
#endif

/* RENDERTARGETS: 14,15 */
layout(location = 0) out vec4 fogContribution;
layout(location = 1) out vec4 fogGuide;

uniform sampler2D colortex14;

void main() {
    ivec2 fullPixel;
    if (!selectedFullPixel(gl_FragCoord.xy, textureSize(colortex14, 0), fullPixel)) {
        fogContribution = vec4(0.0);
        fogGuide = vec4(0.0);
        return;
    }
    AtmosphereEndpoint endpoint = atmosphereEndpoint(ATMOSPHERE_DEPTH, fullPixel);

#ifdef VEILED_LAYERED_ATMOSPHERE_ACTIVE
    FogResult fog = integrateMedium(endpoint);
#else
    FogResult fog = integrateFog(endpoint, fogExtinction());
#endif

    fogContribution = vec4(fog.radiance, fog.transmittance);
    fogGuide = vec4(endpoint.guide, fog.signedShaft, 1.0);
}
