#include "/lib/lpv/coordinates.glsl"
#include "/lib/lpv/material.glsl"

layout(r32ui) uniform uimage3D veiledMaterialA;
layout(r32ui) uniform uimage3D veiledMaterialB;

uniform mat4 shadowModelViewInverse;
uniform int renderStage;
in vec4 mc_Entity;
in vec4 at_midBlock;

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#include "/lib/lpv/cutout_data.glsl"
#include "/lib/lpv/direct_status.glsl"

layout(rgba32ui) uniform writeonly uimage3D veiledCutouts;
in vec4 mc_midTexCoord;

void captureCutout(ivec3 cell, vec3 corner) {
    vec2 uv = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    vec2 midUv = (gl_TextureMatrix[0] * vec4(mc_midTexCoord.xy, 0.0, 1.0)).xy;
    // The low-X, low-Z top corner of the west face supplies the shared sprite and model offset.
    if (corner.x >= 0.5 || corner.z >= 0.5 || any(greaterThanEqual(uv, midUv))) return;

    vec2 center = corner.xz + cutoutHalfWidth;
    float bottom = corner.y - 1.0;
    if (any(greaterThan(abs(center - 0.5), vec2(0.251))) || bottom < -0.201 || bottom > 0.001) return;

    vec2 upperUv = 2.0 * midUv - uv;
    imageStore(veiledCutouts, cell, uvec4(packCutoutPair(center), packCutoutPair(uv),
        packCutoutPair(upperUv), floatBitsToUint(clamp(bottom, -0.2, 0.0)) + 1u));
}
#else
uniform int frameCounter;
#endif

void captureBlockMaterial() {
    if (renderStage != MC_RENDER_STAGE_TERRAIN_SOLID
            && renderStage != MC_RENDER_STAGE_TERRAIN_CUTOUT
            && renderStage != MC_RENDER_STAGE_TERRAIN_CUTOUT_MIPPED
            && renderStage != MC_RENDER_STAGE_TERRAIN_TRANSLUCENT) return;

    int id = int(mc_Entity.x);
    uint word = materialRecord(id);
    vec3 position = (shadowModelViewInverse * gl_ModelViewMatrix * gl_Vertex).xyz;
    vec3 center = position;
    if (!materialIsInvisibleLight(word)) center += at_midBlock.xyz / 64.0;

    ivec3 cell = ivec3(floor(lpvPosition(center)));
    if (!lpvInside(cell)) return;

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (opticalBaselineDescriptorMatches() && opticalCellKnown(cell)) {
        uint baseline = opticalMaterial(cell);
        if ((renderStage == MC_RENDER_STAGE_TERRAIN_CUTOUT || renderStage == MC_RENDER_STAGE_TERRAIN_CUTOUT_MIPPED)
                && materialShape(baseline) == OPTICAL_CROSS_PLANE
                && materialDescriptorIndex(baseline) == materialDescriptorIndex(word)) {
            captureCutout(cell, lpvPosition(position) - vec3(cell));
        }
        return;
    }
#endif

#ifdef IRIS_FEATURE_BLOCK_EMISSION_ATTRIBUTE
    uint emission = uint(clamp(round(at_midBlock.w), 0.0, 15.0));
    word = materialWithRuntimeEmission(word, emission);
#endif
    if ((frameCounter & 1) == 0) {
        imageAtomicMax(veiledMaterialA, cell, word);
    } else {
        imageAtomicMax(veiledMaterialB, cell, word);
    }
}
