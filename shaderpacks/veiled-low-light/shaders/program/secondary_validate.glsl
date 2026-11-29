#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define SECONDARY_INPUT veiledSecondaryATex
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_transport.glsl"
#include "/lib/lpv/secondary_reduce.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    vec3 stored = readSecondaryInput(cell);
    vec3 expected = iterateSecondary(cell);
    reduceSecondaryMaximum(secondaryMaximum(abs(expected - stored)), directResidualMaximum);
}
#endif
