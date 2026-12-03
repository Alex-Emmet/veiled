#ifndef VEILED_LPV_LIGHT_SOURCES_GLSL
#define VEILED_LPV_LIGHT_SOURCES_GLSL

#include "/lib/lpv/coordinates.glsl"

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
const int lpvLightBinSize = int(VEILED_LPV_LIGHT_BIN_SIZE);
const int lpvLightBinsPerAxis = LPV_SIZE / lpvLightBinSize + 1;
const int lpvLightSourceOccupancyWords = int(VEILED_LPV_LIGHT_SOURCE_OCCUPANCY_WORDS);
const int lpvLightSourceWords = int(VEILED_LPV_LIGHT_SOURCE_WORDS);
const int lpvLightSourceMaskStart = int(VEILED_LPV_LIGHT_SOURCE_MASK_START);
const int lpvLightSourceUncertaintyOffset = int(VEILED_LPV_LIGHT_SOURCE_UNCERTAINTY_OFFSET);

ivec3 lpvLightBinOffset() {
    return (cameraPositionInt - lpvSize / 2) & (lpvLightBinSize - 1);
}

ivec3 lpvLightBin(ivec3 cell) {
    ivec3 shifted = cell + lpvLightBinOffset();
    return (shifted - (shifted & (lpvLightBinSize - 1))) / lpvLightBinSize;
}

int lpvLightBinRow(ivec3 bin) {
    return bin.x + lpvLightBinsPerAxis * (bin.y + lpvLightBinsPerAxis * bin.z);
}

#ifdef LPV_SOURCE_WRITE
layout(r32ui) uniform uimage2D veiledLightSources;

void clearLpvLightBin(ivec3 bin) {
    int row = lpvLightBinRow(bin);
    for (int column = 0; column < int(VEILED_LPV_LIGHT_SOURCE_ROW_WIDTH); ++column) {
        imageStore(veiledLightSources, ivec2(column, row), uvec4(0u));
    }
}

void flagLpvLightBin(ivec3 bin, uint flags) {
    imageAtomicOr(veiledLightSources, ivec2(0, lpvLightBinRow(bin)), flags);
}

void registerLpvLightSource(ivec3 cell, bool uncertain) {
    ivec3 local = (cell + lpvLightBinOffset()) & (lpvLightBinSize - 1);
    int index = local.x + lpvLightBinSize * (local.y + lpvLightBinSize * local.z);
    int word = index / 32;
    int row = lpvLightBinRow(lpvLightBin(cell));
    int offset = uncertain ? lpvLightSourceUncertaintyOffset : 0;
    imageAtomicOr(veiledLightSources, ivec2(offset + lpvLightSourceMaskStart + word, row), 1u << uint(index & 31));
    imageAtomicOr(veiledLightSources, ivec2(offset + 1 + word / 32, row), 1u << uint(word & 31));
}

uint lpvLightSourceWord(ivec2 texel) {
    return imageLoad(veiledLightSources, texel).r;
}
#else
uniform usampler2D veiledLightSourcesTex;

uint lpvLightSourceWord(ivec2 texel) {
    return texelFetch(veiledLightSourcesTex, texel, 0).r;
}
#endif

uint lpvLightSourceFlags(int row) {
    return lpvLightSourceWord(ivec2(0, row));
}

uint lpvLightSourceMask(int row, int word, bool uncertain) {
    int offset = uncertain ? lpvLightSourceUncertaintyOffset : 0;
    return lpvLightSourceWord(ivec2(offset + lpvLightSourceMaskStart + word, row));
}

uint lpvLightSourceOccupancy(int row, int word, bool uncertain) {
    int offset = uncertain ? lpvLightSourceUncertaintyOffset : 0;
    return lpvLightSourceWord(ivec2(offset + 1 + word, row));
}

int lpvFirstLightSourceBit(uint mask) {
    int bit = 0;
    for (int width = 16; width != 0; width /= 2) {
        uint lower = (1u << uint(width)) - 1u;
        if ((mask & lower) != 0u) continue;
        mask >>= uint(width);
        bit += width;
    }
    return bit;
}

ivec3 lpvLightSourceCell(ivec3 bin, int bit) {
    ivec3 local = ivec3(bit % lpvLightBinSize, bit / lpvLightBinSize % lpvLightBinSize,
        bit / (lpvLightBinSize * lpvLightBinSize));
    return bin * lpvLightBinSize + local - lpvLightBinOffset();
}
#endif

#endif
