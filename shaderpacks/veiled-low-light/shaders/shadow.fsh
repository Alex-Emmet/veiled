#version 330 compatibility
#include "/lib/pipeline/features.glsl"
#ifdef VEILED_COLORED_CELESTIAL_SHADOWS_ACTIVE
#extension GL_ARB_shader_image_load_store : require
#define VEILED_CELESTIAL_LAYER_CAPTURE
#include "/lib/shadow/celestial_layers.glsl"
flat in int celestialMaterial;
#endif
#include "/lib/optics/coverage.glsl"

const float shadowDistance = 64.0;
const float voxelDistance = 64.0;
#include "/lib/shadow/generated_settings.glsl"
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
    bool cutoutTerrain = renderStage == MC_RENDER_STAGE_TERRAIN_CUTOUT
        || renderStage == MC_RENDER_STAGE_TERRAIN_CUTOUT_MIPPED;
#ifdef VEILED_SEPARATE_AO
    if (renderStage == MC_RENDER_STAGE_TERRAIN_SOLID || cutoutTerrain) {
        shadowColor.a = texel.a;
    }
#endif
    if (cutoutTerrain) {
        if (!veiledCoveredByCutout(texel.a, veiledTerrainCutout)) discard;
    } else if (shadowColor.a <= 0.0 || shadowColor.a < alphaTestRef) discard;
    if (renderStage == MC_RENDER_STAGE_TERRAIN_TRANSLUCENT) {
#ifdef VEILED_COLORED_CELESTIAL_SHADOWS_ACTIVE
        if (gl_FrontFacing) {
            captureCelestialLayer(ivec2(gl_FragCoord.xy), gl_FragCoord.z, materialRecord(celestialMaterial));
        }
#endif
        discard;
    }
}
