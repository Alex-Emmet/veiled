#ifndef VEILED_LPV_LANTERN_SOURCES_GLSL
#define VEILED_LPV_LANTERN_SOURCES_GLSL

#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/material.glsl"

uniform usampler2D veiledLanternSourcesTex;
uniform int veiledLanternGeneration;
const int veiledLanternCapacity = int(VEILED_LANTERN_SOURCE_CAPACITY);
const int veiledLanternSourceTexels = int(VEILED_LANTERN_SOURCE_TEXELS);

int veiledLanternCount() {
    if (veiledLanternGeneration == 0) return 0;
    if (textureSize(veiledLanternSourcesTex, 0) != ivec2(1 + veiledLanternSourceTexels * veiledLanternCapacity, 1))
        return -1;

    uvec4 header = texelFetch(veiledLanternSourcesTex, ivec2(0), 0);
    if (header.x != uint(veiledLanternGeneration) || header.y > uint(veiledLanternCapacity)) return -1;
    return int(header.y);
}

vec4 veiledLanternSource(int index) {
    return uintBitsToFloat(texelFetch(veiledLanternSourcesTex, ivec2(1 + veiledLanternSourceTexels * index, 0), 0));
}

ivec4 veiledLanternGroup(int index) {
    return ivec4(texelFetch(veiledLanternSourcesTex, ivec2(2 + veiledLanternSourceTexels * index, 0), 0));
}

bool veiledLanternHasProxy(ivec3 position) {
    return position.y != (-2147483647 - 1);
}

int veiledLanternGroupFirst(ivec4 group) {
    return group.w & 31;
}

int veiledLanternGroupCount(ivec4 group) {
    return (group.w >> 5) & 31;
}

bool veiledLanternAdmitted(ivec4 group, int count) {
    int first = veiledLanternGroupFirst(group);
    int end = first + veiledLanternGroupCount(group);
    if (first == end || end > count) return false;

    for (int member = first; member < end; ++member) {
        vec4 source = veiledLanternSource(member);
        if (source.w <= 0.0) return false;
        ivec3 cell = ivec3(floor(lpvPosition(source.xyz)));
        if (!opticalCellKnown(cell) || (opticalSceneCell(cell) & VEILED_SCENE_EMPTY) == 0u) return false;
    }

    if (!veiledLanternHasProxy(group.xyz)) return true;
    ivec3 cell = group.xyz - cameraPositionInt + lpvSize / 2;
    if (!opticalCellKnown(cell) || (opticalSceneCell(cell) & VEILED_SCENE_EMPTY) == 0u) return false;

    uint material = opticalMaterial(cell);
    return materialEmitterKind(material) == OPTICAL_EMITTER_QUADRATURE && materialEmissionLevel(material) == 15u;
}

// True only when unknown cells, rather than a known rejection, kept the group from admission.
bool veiledLanternEvidenceMissing(ivec4 group, int count) {
    int first = veiledLanternGroupFirst(group);
    int end = first + veiledLanternGroupCount(group);
    if (first == end || end > count) return false;

    bool missing = false;
    for (int member = first; member < end; ++member) {
        vec4 source = veiledLanternSource(member);
        if (source.w <= 0.0) return false;
        ivec3 cell = ivec3(floor(lpvPosition(source.xyz)));
        if (!opticalCellKnown(cell)) missing = true;
        else if ((opticalSceneCell(cell) & VEILED_SCENE_EMPTY) == 0u) return false;
    }
    if (!veiledLanternHasProxy(group.xyz)) return missing;

    ivec3 cell = group.xyz - cameraPositionInt + lpvSize / 2;
    if (!opticalCellKnown(cell)) return true;
    uint material = opticalMaterial(cell);
    if ((opticalSceneCell(cell) & VEILED_SCENE_EMPTY) == 0u || materialEmitterKind(material) != OPTICAL_EMITTER_QUADRATURE
            || materialEmissionLevel(material) != 15u) return false;
    return missing;
}

bool veiledLanternReplacesProxy(ivec3 cell, int count) {
    ivec3 world = cell + cameraPositionInt - lpvSize / 2;
    for (int first = 0; first < count;) {
        ivec4 group = veiledLanternGroup(first);
        if (all(equal(world, group.xyz)) && veiledLanternAdmitted(group, count)) return true;
        first += max(1, veiledLanternGroupCount(group));
    }
    return false;
}

uint veiledAnalyticLanternHands() {
    uint hands = 0u;
    int count = veiledLanternCount();
    for (int index = 0; index < count; ++index) {
        ivec4 group = veiledLanternGroup(index);
        uint hand = uint(group.w >> 10);
        if (hand != 0u && veiledLanternAdmitted(group, count)) hands |= hand;
    }
    return hands;
}

#endif
