#version 330 compatibility
#include "/lib/pipeline/features.glsl"
#include "/lib/color.glsl"
#include "/lib/skylight.glsl"

#if defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE) || defined(VEILED_DIRECT_LIGHT_HISTORY_ACTIVE)
#define VEILED_FORWARD_ALPHA
#endif
#ifdef VEILED_LAYERED_ATMOSPHERE_ACTIVE
#include "/lib/atmosphere/layers.glsl"
#endif

#include "/lib/pipeline/geometry_outputs.glsl"
uniform sampler2D gtexture;
in vec4 vertexColor;
in vec2 uv;
in vec2 lightLevels;
in vec3 viewPosition;

void main() {
    vec4 weather = vertexColor * texture(gtexture, uv);
    float distanceToCamera = length(viewPosition);
    vec3 illumination = skyIrradiance() * (0.38 + 0.62 * lightLevels.y)
        + vec3(0.74, 0.93, 1.08) * pow(lightLevels.x, 2.0) + vec3(0.028);
    float fade = 1.0 - smoothstep(12.0, 40.0, distanceToCamera);
    float alpha = weather.a * fade;
    if (alpha <= 0.0) discard;
    vec3 radiance = toLinear(weather.rgb) * illumination;
    vec4 shaft = vec4(0.0);
#if defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE) && !defined(VEILED_SURFACE_DEBUG) && VEILED_RENDER_DEBUG != 10
    FogResult transfer = forwardAtmosphere(viewPosition, gl_FragCoord.xy);
    radiance = applyAtmosphere(transfer, radiance);
    shaft = vec4(transfer.signedShaft, 0.0, 0.0, alpha);
#endif
    writeGeometryOutputs(vec4(radiance, alpha), shaft, vec4(0.0), 1.0, vec4(0.0),
        vec4(0.0), vec4(0.0), vec4(0.0), vec4(0.0), vec4(0.0));
}
