#ifndef VEILED_ACTOR_TEXTURE_GLSL
#define VEILED_ACTOR_TEXTURE_GLSL

#include "/lib/pipeline/generated_contract.glsl"

uniform usampler2D veiledSceneActorMeshTex;

bool veiledActorTextureMatches() {
    return all(equal(textureSize(veiledSceneActorMeshTex, 0),
        ivec2(VEILED_SCENE_ACTOR_MESH_WIDTH, VEILED_SCENE_ACTOR_MESH_HEIGHT)));
}

uvec4 veiledActorTexel(int column, int row) {
    return texelFetch(veiledSceneActorMeshTex, ivec2(column, row), 0);
}

#endif
