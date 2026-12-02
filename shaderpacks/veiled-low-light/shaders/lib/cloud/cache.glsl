#include "/lib/cloud/generation.glsl"
uniform sampler2D colortex17;

vec4 cloudShapeIdentity(ivec2 extent) {
    return vec4(vec2(extent), veiledCloudShapeEpoch);
}
