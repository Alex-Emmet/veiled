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
    vec3 sky = isEyeInWater != 0 ? toLinear(fogColor) : evaluateSkyRadiance(direction);
    background = vec4(sky, 1.0);
}
