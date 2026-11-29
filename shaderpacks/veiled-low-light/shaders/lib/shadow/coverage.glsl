#ifndef VEILED_SHADOW_COVERAGE_GLSL
#define VEILED_SHADOW_COVERAGE_GLSL

uniform float veiledCasterDistance;

float shadowCasterDistance() {
    return veiledCasterDistance == 0.0 ? 64.0 : clamp(veiledCasterDistance, 0.0, 64.0);
}

float shadowCasterCoverage(vec3 position) {
    float distance = shadowCasterDistance();
    if (distance <= 0.0) return 0.0;

    float distanceToCamera = max(abs(position.x), abs(position.z));
    return 1.0 - smoothstep(max(0.0, distance - 12.0), distance, distanceToCamera);
}

#endif
