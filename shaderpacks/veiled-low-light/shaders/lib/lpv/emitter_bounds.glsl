#ifndef VEILED_LPV_EMITTER_BOUNDS_GLSL
#define VEILED_LPV_EMITTER_BOUNDS_GLSL

#include "/lib/lpv/direct_status.glsl"
#include "/lib/scene/cube_faces.glsl"

const float bakedEmitterFaceOffset = 0.0001;

uint bakedEmitterSupport(ivec3 cell, out vec3 lower, out vec3 upper) {
    uint data = opticalSceneCell(cell);
    uint model = (data >> VEILED_SCENE_CUBE_SHIFT) & VEILED_SCENE_CUBE_MASK;
    if (model == 0u || model > VEILED_SCENE_CUBE_CAPACITY) return directUnsupportedEmitter;
    int row = int(model) - 1;
    uvec3 record = texelFetch(veiledSceneCubeFacesTex, ivec2(int(VEILED_SCENE_TERRAIN_HEADER), row), 0).rgb;
    uint generation = (data >> VEILED_SCENE_CUBE_GENERATION_SHIFT) & VEILED_SCENE_CUBE_GENERATION_MASK;
    if (record.b != generation) return directGenerationMismatch;
    if (record.r == 0u || record.r > VEILED_SCENE_TERRAIN_MAX_QUADS) return directUnsupportedEmitter;

    lower = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, ivec2(int(VEILED_SCENE_TERRAIN_BOUNDS_MIN), row), 0).rgb);
    upper = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, ivec2(int(VEILED_SCENE_TERRAIN_BOUNDS_MAX), row), 0).rgb);
    // Positive comparisons also reject non-finite data.
    bool valid = all(greaterThanEqual(lower, vec3(0.0))) && all(lessThanEqual(upper, vec3(1.0)))
        && all(greaterThanEqual(upper, lower));
    return valid ? 0u : directUnsupportedEmitter;
}

bool bakedEmitterHasVolume(vec3 lower, vec3 upper) {
    return all(greaterThan(upper, lower));
}

uint boundedEmitterBounds(ivec3 cell, out vec3 lower, out vec3 upper) {
    uint flags = bakedEmitterSupport(cell, lower, upper);
    if (flags != 0u) return flags;
    return bakedEmitterHasVolume(lower, upper) ? 0u : directUnsupportedEmitter;
}

#endif
