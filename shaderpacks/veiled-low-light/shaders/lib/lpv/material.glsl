#ifndef VEILED_LPV_MATERIAL_GLSL
#define VEILED_LPV_MATERIAL_GLSL

#include "/lib/lpv/catalogue.glsl"

bool materialIsUnknown(uint word) {
    return materialShape(word) == OPTICAL_UNKNOWN;
}

bool materialFaceOpen(uint word, int face) {
    return (materialFaces(word) & (1u << uint(face))) == 0u;
}

vec3 materialEmission(uint word) {
    float level = float(materialEmissionLevel(word)) / 15.0;
    return materialEmissionColor(word) * (3.6 * level * level);
}

#endif
