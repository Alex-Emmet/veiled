#ifndef VEILED_LPV_LIGHT_SOURCES_GLSL
#define VEILED_LPV_LIGHT_SOURCES_GLSL

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
const int lpvLightBinSize = 8;
const int lpvLightBinsPerAxis = LPV_SIZE / lpvLightBinSize + 1;
const int lpvLightSourceCapacity = 8;

ivec3 lpvLightBinOffset() {
    return (cameraPositionInt - lpvSize / 2) & (lpvLightBinSize - 1);
}

ivec3 lpvLightBin(ivec3 cell) {
    return (cell + lpvLightBinOffset()) / lpvLightBinSize;
}

int lpvLightBinRow(ivec3 bin) {
    return bin.x + lpvLightBinsPerAxis * (bin.y + lpvLightBinsPerAxis * bin.z);
}

#ifdef LPV_SOURCE_WRITE
layout(r32ui) uniform uimage2D veiledLightSources;

void clearLpvLightBin(ivec3 bin) {
    imageStore(veiledLightSources, ivec2(0, lpvLightBinRow(bin)), uvec4(0u));
}

void registerLpvLightSource(ivec3 cell) {
    int row = lpvLightBinRow(lpvLightBin(cell));
    uint slot = imageAtomicAdd(veiledLightSources, ivec2(0, row), 1u);
    if (slot >= uint(lpvLightSourceCapacity)) return;

    uint packedCell = uint(cell.x + LPV_SIZE * (cell.y + LPV_SIZE * cell.z));
    imageStore(veiledLightSources, ivec2(int(slot) + 1, row), uvec4(packedCell));
}
#else
uniform usampler2D veiledLightSourcesTex;

int lpvLightSourceCount(ivec3 bin) {
    return int(texelFetch(veiledLightSourcesTex, ivec2(0, lpvLightBinRow(bin)), 0).r);
}

ivec3 lpvLightSourceCell(ivec3 bin, int slot) {
    int packedCell = int(texelFetch(veiledLightSourcesTex, ivec2(slot + 1, lpvLightBinRow(bin)), 0).r);
    return ivec3(packedCell % LPV_SIZE, packedCell / LPV_SIZE % LPV_SIZE, packedCell / (LPV_SIZE * LPV_SIZE));
}
#endif
#endif

#endif
