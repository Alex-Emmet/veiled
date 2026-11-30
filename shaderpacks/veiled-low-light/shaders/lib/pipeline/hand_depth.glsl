#ifndef VEILED_HAND_DEPTH_GLSL
#define VEILED_HAND_DEPTH_GLSL

#if defined(VEILED_SURFACE_GUIDE) || defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE)
uniform sampler2D colortex9;
#endif

vec4 handDepthGuide(ivec2 pixel) {
#if defined(VEILED_SURFACE_GUIDE) || defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE)
    return texelFetch(colortex9, pixel, 0);
#else
    return vec4(0.0);
#endif
}

bool isHandDepth(vec4 guide) {
    return guide.w < -0.5;
}

#endif
