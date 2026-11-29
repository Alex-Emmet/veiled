#include "/lib/lpv/propagate.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    propagateCell(ivec3(gl_GlobalInvocationID));
}
