#include "/lib/cloud/shapeField.glsl"
#include "/lib/cloud/cache.glsl"

/* RENDERTARGETS: 17 */
layout(location = 0) out vec4 descriptor;

void main() {
    descriptor = cloudShapeIdentity(textureSize(colortex10, 0));
}
