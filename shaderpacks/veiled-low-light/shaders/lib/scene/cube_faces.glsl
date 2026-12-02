#ifndef VEILED_SCENE_CUBE_FACES_GLSL
#define VEILED_SCENE_CUBE_FACES_GLSL

uniform usampler2D veiledSceneCubeFacesTex;

mat3x2 veiledSceneUvFrame(int face, int cube) {
    int x = face * int(VEILED_SCENE_CUBE_CORNERS);
    int y = cube - 1;
    vec2 a = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, ivec2(x, y), 0).xy);
    vec2 b = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, ivec2(x + 1, y), 0).xy);
    vec2 c = uintBitsToFloat(texelFetch(veiledSceneCubeFacesTex, ivec2(x + 2, y), 0).xy);
    return mat3x2(a, b - a, c - a);
}

vec2 veiledSceneTexcoord(int face, int cube, vec2 point) {
    return veiledSceneUvFrame(face, cube) * vec3(1.0, point);
}

#endif
