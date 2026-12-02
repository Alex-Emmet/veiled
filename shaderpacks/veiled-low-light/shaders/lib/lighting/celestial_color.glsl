#ifndef VEILED_CELESTIAL_COLOR_GLSL
#define VEILED_CELESTIAL_COLOR_GLSL

vec3 veiledSunColor(float elevation) {
    return mix(vec3(1.0, 0.57, 0.30), vec3(1.0, 0.94, 0.82), smoothstep(0.0, 0.45, elevation));
}

#endif
