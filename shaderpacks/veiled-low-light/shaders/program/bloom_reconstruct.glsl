#include "/lib/bloom/filter.glsl"

layout(location = 0) out vec4 bloom;
uniform sampler2D BLOOM_SOURCE;
uniform sampler2D BLOOM_TARGET;
uniform float viewWidth;
uniform float viewHeight;
in vec2 uv;

void main() {
    float radius = BLOOM_RADIUS;
    vec2 stepUv = radius * vec2(viewHeight / viewWidth, 1.0);
    vec4 fine = textureLod(BLOOM_TARGET, bloomUv(uv, textureSize(BLOOM_TARGET, 0)), 0.0);
#if VEILED_RENDER_DEBUG == BLOOM_DEBUG_LEVEL
    bloom = fine;
#else
    bloom = mix(fine, bloomTent(BLOOM_SOURCE, uv, stepUv), 0.55);
#endif
}
