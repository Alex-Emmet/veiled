#include "/lib/bloom/extract.glsl"

/* RENDERTARGETS: 18 */
layout(location = 0) out vec4 bloom;
uniform sampler2D colortex0;
uniform sampler2D colortex18;

void main() {
    bloom = extractBloomFootprint(colortex0, textureSize(colortex0, 0), textureSize(colortex18, 0));
}
