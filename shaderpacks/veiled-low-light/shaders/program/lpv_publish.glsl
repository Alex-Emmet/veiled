#include "/lib/lpv/propagate.glsl"

layout(local_size_x = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);

void main() {
    publishLpvState(0, lpvIdentity(frameCounter));
    publishLpvState(1, uvec4(uvec3(cameraPositionInt), lpvMaterialStamp()));
}
