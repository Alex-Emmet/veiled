#ifndef VEILED_OPTICS_COVERAGE_GLSL
#define VEILED_OPTICS_COVERAGE_GLSL

// Iris terrain cutout programs use HALF_ALPHA with a strict comparison.
const float veiledTerrainCutout = 0.5;

bool veiledCoveredByCutout(float filteredAlpha, float cutoff) {
    return filteredAlpha > cutoff;
}

#endif
