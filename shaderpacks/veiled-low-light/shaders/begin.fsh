#version 330 compatibility
#include "/lib/pipeline/features.glsl"
#include "/lib/pipeline/resources.glsl"
#include "/lib/atmosphere/sky.glsl"
#include "/lib/pipeline/depth.glsl"

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 background;

in vec2 uv;

void main() {
    vec3 direction = worldDirectionFromView(viewPointAtDepth(uv, 0.5));
    float sunWidth = 0.0;
    float moonWidth = 0.0;
#ifdef VEILED_ROUND_SUN
    sunWidth = fwidth(max(dot(direction, worldDirectionFromView(sunPosition)), 0.0));
#endif
#ifdef VEILED_ROUND_MOON
    moonWidth = fwidth(length(moonDiscPoint(direction, worldDirectionFromView(moonPosition))));
#endif
    vec3 sky = isEyeInWater != 0 ? toLinear(fogColor)
        : evaluateSkyRadiance(direction, sunWidth, moonWidth, veiledSkyCelestialDiscs, false);
    background = vec4(sky, 1.0);
}
