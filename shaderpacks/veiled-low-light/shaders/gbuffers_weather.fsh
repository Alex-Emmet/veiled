#version 330 compatibility
#include "/lib/pipeline/features.glsl"
#include "/lib/color.glsl"
#include "/lib/skylight.glsl"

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
    if (weather.a * fade <= 0.0) discard;
    writeGeometryOutputs(vec4(toLinear(weather.rgb) * illumination, weather.a * fade),
        vec4(0.0), vec4(0.0), 1.0);
}
