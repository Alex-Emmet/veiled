out vec4 vertexColor;
#ifdef TEXTURED
out vec2 uv;
#endif
#ifdef LIT
out vec2 lightLevels;
out vec3 viewPosition;
#endif
#ifdef TERRAIN
in vec4 mc_Entity;
flat out int material;
out vec3 viewNormal;
#endif

void main() {
    gl_Position = ftransform();
    vertexColor = gl_Color;
#ifdef TEXTURED
    uv = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
#endif
#ifdef LIT
    lightLevels = clamp(gl_MultiTexCoord1.xy / 240.0, 0.0, 1.0);
    viewPosition = (gl_ModelViewMatrix * gl_Vertex).xyz;
#endif
#ifdef TERRAIN
    material = int(mc_Entity.x);
    viewNormal = gl_NormalMatrix * gl_Normal;
#endif
}
