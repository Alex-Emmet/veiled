#ifndef VEILED_LPV_CURRENT_MATERIAL_GLSL
#define VEILED_LPV_CURRENT_MATERIAL_GLSL

#include "/lib/lpv/resources.glsl"
#include "/lib/lpv/material.glsl"

uint sampledMaterial(ivec3 cell) {
    return lpvWriteA() ? texelFetch(veiledMaterialATex, cell, 0).r
        : texelFetch(veiledMaterialBTex, cell, 0).r;
}

#endif
