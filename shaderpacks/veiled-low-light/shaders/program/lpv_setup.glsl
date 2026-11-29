#include "/lib/lpv/propagate.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    imageStore(veiledMaterialA, cell, uvec4(0u));
    imageStore(veiledMaterialB, cell, uvec4(0u));
    imageStore(veiledLightA, cell, vec4(0.0));
    imageStore(veiledLightB, cell, vec4(0.0));

    if (cell.y == 0 && cell.z == 0 && cell.x < 2) {
        imageStore(veiledLpvStateA, cell.xy, uvec4(0u));
        imageStore(veiledLpvStateB, cell.xy, uvec4(0u));
    }
}
