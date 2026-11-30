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
    // Match the rgba16f write in secondary_step before measuring storage stability.
    vec3 quantized = vec3(unpackHalf2x16(packHalf2x16(expected.xy)),
        unpackHalf2x16(packHalf2x16(vec2(expected.z, 0.0))).x);
    reduceSecondaryMaximum(secondaryMaximum(abs(expected - stored)), directResidualMaximum);
    reduceSecondaryMaximum(secondaryMaximum(abs(quantized - stored)), directStorageDeltaMaximum);
}
#endif
