#version 330 compatibility
#include "/lib/pipeline/features.glsl"

const float shadowDistance = 64.0;
const float voxelDistance = 64.0;
const int shadowMapResolution = 2048;
const bool shadowtex0Nearest = true;

uniform sampler2D gtexture;
uniform float alphaTestRef;
uniform int renderStage;
in vec2 uv;
in vec4 vertexColor;
layout(location = 0) out vec4 shadowColor;

void main() {
    vec4 texel = texture(gtexture, uv);
    shadowColor = texel * vertexColor;
#ifdef VEILED_SEPARATE_AO
    if (renderStage == MC_RENDER_STAGE_TERRAIN_SOLID
            || renderStage == MC_RENDER_STAGE_TERRAIN_CUTOUT
            || renderStage == MC_RENDER_STAGE_TERRAIN_CUTOUT_MIPPED) {
        shadowColor.a = texel.a;
    }
#endif
    if (renderStage == MC_RENDER_STAGE_TERRAIN_TRANSLUCENT) discard;
    if (shadowColor.a <= 0.0 || shadowColor.a < alphaTestRef) discard;
}
