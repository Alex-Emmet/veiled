#include "/lib/pipeline/features.glsl"
#include "/lib/cloud/source.glsl"
#include "/lib/cloud/shapeField.glsl"
#include "/lib/cloud/cache.glsl"

/* RENDERTARGETS: 10 */
layout(location = 0) out float shapeOut;

void main() {
    ivec2 extent = textureSize(colortex10, 0);
    if (all(equal(texelFetch(colortex17, ivec2(0), 0), cloudShapeIdentity(extent)))) {
        shapeOut = texelFetch(colortex10, ivec2(gl_FragCoord.xy), 0).r;
        return;
    }

    vec2 patternPosition = cloudFieldPosition(gl_FragCoord.xy, extent);

    shapeOut = cloudShapeFromSource(
        patternPosition,
        vec2(1.0),
        textureSize(colortex7, 0)
    );
}
