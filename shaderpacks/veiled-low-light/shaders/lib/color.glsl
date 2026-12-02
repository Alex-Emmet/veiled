#ifndef VEILED_COLOR_GLSL
#define VEILED_COLOR_GLSL

float luminance(vec3 rgb) {
    return dot(rgb, vec3(0.2126, 0.7152, 0.0722));
}

vec3 toLinear(vec3 rgb) {
    rgb = max(rgb, vec3(0.0));
    return mix(rgb / 12.92, pow((rgb + 0.055) / 1.055, vec3(2.4)),
        greaterThan(rgb, vec3(0.04045)));
}

vec3 toSrgb(vec3 rgb) {
    rgb = max(rgb, vec3(0.0));
    return mix(12.92 * rgb, 1.055 * pow(rgb, vec3(1.0 / 2.4)) - 0.055,
        greaterThan(rgb, vec3(0.0031308)));
}

#endif
