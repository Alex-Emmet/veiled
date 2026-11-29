#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define LPV_SOURCE_WRITE
#define DIRECT_STATUS_WRITE
#define DIRECT_SOURCE_VALIDATION
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/light_sources.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    ivec3 bin = ivec3(gl_GlobalInvocationID);
    if (any(greaterThanEqual(bin, ivec3(lpvLightBinsPerAxis)))) return;
    int row = lpvLightBinRow(bin);
    uint count = imageLoad(veiledLightSources, ivec2(0, row)).r;
    if (count > uint(lpvLightSourceCapacity)) {
        flagDirectSourceStatus(directSourceOverflow);
        return;
    }

    uint cells[lpvLightSourceCapacity];
    for (int i = 0; i < int(count); ++i) {
        cells[i] = imageLoad(veiledLightSources, ivec2(i + 1, row)).r;
    }
    for (int i = 1; i < int(count); ++i) {
        uint value = cells[i];
        int j = i;
        while (j > 0 && cells[j - 1] > value) {
            cells[j] = cells[j - 1];
            --j;
        }
        cells[j] = value;
    }
    for (int i = 0; i < int(count); ++i) {
        imageStore(veiledLightSources, ivec2(i + 1, row), uvec4(cells[i]));
    }
}
#endif
