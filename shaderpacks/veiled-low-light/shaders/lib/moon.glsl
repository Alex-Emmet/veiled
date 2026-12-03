#ifndef VEILED_MOON_GLSL
#define VEILED_MOON_GLSL

vec2 moonDiscPoint(vec3 viewDirection, vec3 moonDirection) {
    vec3 north = vec3(0.0, 0.0, -1.0);
    vec3 right = normalize(cross(moonDirection, north));
    vec3 up = cross(right, moonDirection);
    return vec2(dot(viewDirection, right), dot(viewDirection, up)) / sin(radians(2.7));
}

vec4 roundMoon(vec3 viewDirection, vec3 moonDirection, float radiusPixelWidth) {
    vec2 point = moonDiscPoint(viewDirection, moonDirection);
    float radius = length(point);
    float pixel = max(radiusPixelWidth, 0.001);
    if (dot(viewDirection, moonDirection) <= 0.0 || radius >= 1.0 + pixel) return vec4(0.0);

    float phase = moonPhaseAngle();
    vec3 surface = vec3(point, sqrt(max(0.0, 1.0 - dot(point, point))));
    float incidence = max(dot(surface, vec3(-sin(phase), 0.0, cos(phase))), 0.0);
    float maria = 0.21 * (1.0 - smoothstep(0.10, 0.42, length(point - vec2(-0.35, 0.29))))
        + 0.17 * (1.0 - smoothstep(0.08, 0.34, length(point - vec2(0.29, 0.24))))
        + 0.16 * (1.0 - smoothstep(0.05, 0.28, length(point - vec2(0.03, -0.21))));
    float crater = 0.11 * (1.0 - smoothstep(0.02, 0.08, length(point - vec2(-0.28, -0.48))));
    float albedo = 1.0 - maria - crater;
    float earthshine = 0.0017 * (1.0 - moonIlluminatedFraction());
    float light = (0.24 * pow(incidence, 0.65) + earthshine) * albedo;
    float opacity = (1.0 - smoothstep(1.0 - pixel, 1.0 + pixel, radius))
        * smoothstep(-0.05, 0.02, moonDirection.y) * (1.0 - rainStrength);
    return vec4(light * vec3(0.95, 0.98, 1.0), opacity);
}

#endif
