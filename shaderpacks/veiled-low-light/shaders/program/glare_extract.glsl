#include "/lib/bloom/extract.glsl"

/* RENDERTARGETS: 5 */
layout(location = 0) out vec4 glare;

uniform sampler2D colortex0;
#ifndef VEILED_FULL_SIZE_GLARE
uniform sampler2D colortex5;
#endif

void main() {
    ivec2 extent = textureSize(colortex0, 0);
#ifdef VEILED_FULL_SIZE_GLARE
    ivec2 glareExtent = extent;
#else
    ivec2 glareExtent = textureSize(colortex5, 0);
#endif
    glare = extractBloomFootprint(colortex0, extent, glareExtent);
}
