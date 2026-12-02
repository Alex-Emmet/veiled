#ifndef VEILED_SCENE_LIGHT_LEVELS_GLSL
#define VEILED_SCENE_LIGHT_LEVELS_GLSL

vec2 veiledSceneLightLevels(uint cell) {
    return vec2((cell >> VEILED_SCENE_BLOCK_LIGHT_SHIFT) & 15u,
        (cell >> VEILED_SCENE_SKY_LIGHT_SHIFT) & 15u) / 15.0;
}

#endif
