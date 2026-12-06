#include "/lib/lpv/propagate.glsl"

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lpv/direct_publication.glsl"
#ifdef VEILED_DIRECT_LIGHT_HISTORY_ACTIVE
#include "/lib/lighting/local_history_descriptor.glsl"
#endif
#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#include "/lib/lpv/secondary_publication.glsl"
#endif
#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
#include "/lib/lpv/wide_publication.glsl"
#endif
#endif

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    imageStore(veiledMaterialA, cell, uvec4(0u));
    imageStore(veiledMaterialB, cell, uvec4(0u));
    imageStore(veiledLightA, cell, vec4(0.0));
    imageStore(veiledLightB, cell, vec4(0.0));

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
    if (cell.y == 0 && cell.z == 0 && cell.x < 2) {
        writeLightingStatus(directDescriptorRow(cell.x), directFrame, 0xffffffffu);
#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
        writeLightingStatus(wideDescriptorRow(cell.x), directFrame, 0xffffffffu);
#endif
#ifdef VEILED_DIRECT_LIGHT_HISTORY_ACTIVE
        writeLightingStatus(veiledLocalHistoryRow(cell.x), localHistoryFrame, 0xffffffffu);
#endif
#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
        writeLightingStatus(secondaryDescriptorRow(cell.x), directFrame, 0xffffffffu);
#endif
    }
#endif

    if (cell.y == 0 && cell.z == 0 && cell.x < 2) {
        imageStore(veiledLpvStateA, cell.xy, uvec4(0u));
        imageStore(veiledLpvStateB, cell.xy, uvec4(0u));
    }
}
