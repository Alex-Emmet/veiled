uniform float sunAngle;
uniform float rainStrength;
uniform int moonPhase;
uniform bool hasSkylight;

float daylight() {
    float elevation = sin(6.2831853 * sunAngle);
    return smoothstep(-0.12, 0.28, elevation);
}

float moonlight() {
    float illuminated = 0.5 + 0.5 * cos(float(moonPhase) * 0.78539816);
    float elevation = sqrt(max(-sin(6.2831853 * sunAngle), 0.0));
    return 0.0015 + 0.014 * illuminated * elevation;
}

vec3 skyIrradiance() {
    if (!hasSkylight) return vec3(0.0);
    return mix(moonlight() * vec3(0.75, 0.93, 1.14), vec3(1.15, 1.22, 1.30), daylight())
        * mix(1.0, 0.40, rainStrength);
}
