#include "/lib/pipeline/features.glsl"
#include "/lib/temporal/jitter.glsl"

#if defined(VEILED_TEMPORAL_MOTION_ACTIVE) && defined(ENTITY) && !defined(VEILED_FORWARD_ALPHA) && !defined(VEILED_FORWARD_ADDITIVE)
uniform int blockEntityId;
uniform sampler2D veiledActorMotion;
uniform mat4 gbufferPreviousModelView;
uniform mat4 gbufferPreviousProjection;
flat out float actorOwner;
out vec4 actorPreviousClip;
out float actorPreviousDepth;
out vec3 actorPreviousNormal;

void projectActorVertex(int vertexTag) {
    actorOwner = 0.0;
    actorPreviousClip = vec4(0.0);
    actorPreviousDepth = 0.0;
    actorPreviousNormal = vec3(0.0);
    int row = vertexTag - int(VEILED_TEMPORAL_ACTOR_VERTEX_TAG);
    if (row < 0 || row >= int(VEILED_TEMPORAL_ACTOR_CAPACITY)) return;
    if (textureSize(veiledActorMotion, 0).x != int(VEILED_TEMPORAL_ACTOR_TEXTURE_COLUMNS)) return;

    vec2 owner = texelFetch(veiledActorMotion, ivec2(4, row), 0).xy;
    actorOwner = owner.x;
    if (actorOwner == 0.0 || owner.y != 1.0) return;

    mat4 currentToPrevious = mat4(
        texelFetch(veiledActorMotion, ivec2(0, row), 0),
        texelFetch(veiledActorMotion, ivec2(1, row), 0),
        texelFetch(veiledActorMotion, ivec2(2, row), 0),
        texelFetch(veiledActorMotion, ivec2(3, row), 0)
    );
    vec4 previousView = gbufferPreviousModelView * currentToPrevious * gl_Vertex;
    actorPreviousClip = gbufferPreviousProjection * previousView;
    actorPreviousDepth = -previousView.z;
    actorPreviousNormal = transpose(inverse(mat3(currentToPrevious))) * gl_Normal;
}
#endif

out vec4 vertexColor;
#ifdef TEXTURED
out vec2 uv;
#endif
#ifdef LIT
out vec2 lightLevels;
#endif
#if defined(LIT) || (defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE) && (defined(VEILED_FORWARD_ALPHA) || defined(VEILED_FORWARD_ADDITIVE)))
out vec3 viewPosition;
#endif
#ifdef TERRAIN
in vec4 mc_Entity;
flat out int material;
#endif
#ifdef HAS_SURFACE_NORMAL
out vec3 viewNormal;
#ifdef VEILED_SURFACE_SHADOWS
#include "/lib/shadow/projection.glsl"
uniform mat4 gbufferModelViewInverse;
smooth out vec3 shadowRasterCoord;
#ifdef TERRAIN
in vec4 at_midBlock;
out vec3 blockCenterOffset;
#endif
#endif
#endif

void main() {
    vec4 clip = ftransform();
    clip.xy += 2.0 * taaCurrentJitterUv() * clip.w;
    gl_Position = clip;
#if defined(VEILED_TEMPORAL_MOTION_ACTIVE) && defined(ENTITY) && !defined(VEILED_FORWARD_ALPHA) && !defined(VEILED_FORWARD_ADDITIVE)
    projectActorVertex(blockEntityId);
#endif
    vertexColor = gl_Color;
#ifdef TEXTURED
    uv = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
#endif
#ifdef LIT
    lightLevels = clamp(gl_MultiTexCoord1.xy / 240.0, 0.0, 1.0);
#endif
#if defined(LIT) || (defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE) && (defined(VEILED_FORWARD_ALPHA) || defined(VEILED_FORWARD_ADDITIVE)))
    viewPosition = (gl_ModelViewMatrix * gl_Vertex).xyz;
#endif
#ifdef TERRAIN
    material = int(mc_Entity.x);
#endif
#ifdef HAS_SURFACE_NORMAL
    viewNormal = gl_NormalMatrix * gl_Normal;
#ifdef VEILED_SURFACE_SHADOWS
    vec3 playerPosition = (gbufferModelViewInverse * vec4(viewPosition, 1.0)).xyz;
    shadowRasterCoord = projectPlayerToShadow(playerPosition);
#ifdef TERRAIN
    blockCenterOffset = at_midBlock.xyz / 64.0;
#endif
#endif
#endif
}
