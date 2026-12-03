#ifndef VEILED_SCENE_CUBE_FACES_GLSL
#define VEILED_SCENE_CUBE_FACES_GLSL

uniform usampler2D veiledSceneCubeFacesTex;

uint veiledSceneFaceLayers(int face, int cube) {
    int texel = (face + 1) * int(VEILED_SCENE_CUBE_CORNERS) - 1;
    return texelFetch(veiledSceneCubeFacesTex, ivec2(texel, cube - 1), 0).z;
}

mat3x2 veiledSceneUvFrame(int face, int cube, bool overlay) {
    int x = face * int(VEILED_SCENE_CUBE_CORNERS);
    int y = cube - 1;
    uvec4 first = texelFetch(veiledSceneCubeFacesTex, ivec2(x, y), 0);
    uvec4 second = texelFetch(veiledSceneCubeFacesTex, ivec2(x + 1, y), 0);
    uvec4 third = texelFetch(veiledSceneCubeFacesTex, ivec2(x + 2, y), 0);
    vec2 a = uintBitsToFloat(overlay ? first.zw : first.xy);
    vec2 b = uintBitsToFloat(overlay ? second.zw : second.xy);
    vec2 c = uintBitsToFloat(overlay ? third.zw : third.xy);
    return mat3x2(a, b - a, c - a);
}

#endif
