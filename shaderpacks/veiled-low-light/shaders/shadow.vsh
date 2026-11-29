#version 330 compatibility
#include "/lib/pipeline/features.glsl"
#ifdef VEILED_LPV_ACTIVE
#extension GL_ARB_shader_image_load_store : require
#include "/lib/lpv/capture.glsl"
#endif
#include "/lib/shadow/projection.glsl"

out vec2 uv;
out vec4 vertexColor;

void main() {
#ifdef VEILED_LPV_ACTIVE
    captureBlockMaterial();
#endif
    vec4 clip = ftransform();
    gl_Position = vec4(warpShadowNdc(clip.xy / clip.w) * clip.w, clip.zw);
    uv = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    vertexColor = gl_Color;
}
