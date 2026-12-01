#ifdef VEILED_LAYERED_ATMOSPHERE_ACTIVE
#include "/lib/atmosphere/layers.glsl"
#else
#include "/lib/atmosphere/fog_integrate.glsl"
#endif

/* RENDERTARGETS: 14,15 */
layout(location = 0) out vec4 fogContribution;
layout(location = 1) out vec4 fogGuide;

uniform sampler2D colortex14;
#if defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE) && defined(VEILED_VISIBLE_CLOUDS)
uniform sampler2D colortex12;
uniform sampler2D colortex13;
#endif

void main() {
    fogContribution = vec4(0.0);
    fogGuide = vec4(0.0);
    ivec2 extent = textureSize(colortex14, 0);
    ivec2 fullPixel;
    if (!selectedFullPixel(gl_FragCoord.xy, extent, fullPixel)) return;

    AtmosphereEndpoint endpoint = atmosphereEndpoint(ATMOSPHERE_DEPTH, fullPixel);
#if defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE) && defined(VEILED_VISIBLE_CLOUDS)
    if (any(notEqual(extent, textureSize(colortex12, 0)))
            || any(notEqual(extent, textureSize(colortex13, 0)))) return;

    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 sampleValue = texelFetch(colortex12, pixel, 0);
    vec4 guide = texelFetch(colortex13, pixel, 0);
    CloudResult cloud = CloudResult(sampleValue.rgb, sampleValue.a, guide.z);
    if (!(guide.w >= 0.5) || any(notEqual(guide.xy, endpoint.guide))
            || !validCloudLayer(cloud, endpoint.distanceAlongRay)) return;

    FogResult fog = integrateLayeredAtmosphere(endpoint, cloud);
    fogContribution = vec4(fog.radiance, cloud.opacity);
#elif defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE)
    FogResult fog = integrateMedium(endpoint);
    fogContribution = vec4(fog.radiance, 0.0);
#else
    FogResult fog = integrateFog(endpoint, fogExtinction());
    fogContribution = vec4(fog.radiance, fog.transmittance);
#endif
    fogGuide = vec4(endpoint.guide, fog.signedShaft, 1.0);
}
