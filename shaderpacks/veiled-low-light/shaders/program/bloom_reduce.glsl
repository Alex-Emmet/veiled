#include "/lib/bloom/filter.glsl"

layout(location = 0) out vec4 bloom;
uniform sampler2D BLOOM_SOURCE;
uniform sampler2D BLOOM_TARGET;
in vec2 uv;

void main() {
    bloom = bloomTent(BLOOM_SOURCE, uv, 0.5 / vec2(textureSize(BLOOM_TARGET, 0)));
}
