#include "/lib/lpv/propagate.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

#if LPV_TINT_PASS == 2
uniform float frameTime;
#endif

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID);
#if LPV_TINT_PASS == 0
    reprojectTintCell(cell);
#elif LPV_TINT_PASS == 1
    iterateTintCell(cell, false, 0.0);
#else
    iterateTintCell(cell, true, frameTime);
#endif
}
