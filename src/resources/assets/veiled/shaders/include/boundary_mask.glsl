#ifndef VEILED_BOUNDARY_MASK_GLSL
#define VEILED_BOUNDARY_MASK_GLSL

// Mirrors BoundaryFold.
const int BOUNDARY_CREASE = 2, BOUNDARY_FOLD = 4;
const float CREASE_WIDTH = 0.35, FOLD_WIDTH = 1.0;

// Brightest where the wall touches the terrain, and gone at the edge of the geometry that carries it.
float veiledCreaseGlow(float blocks, float width) {
    return 0.5 * exp(-blocks / 0.1) * (1.0 - smoothstep(0.5 * width, width, blocks));
}

// Zero at the screen center, rising toward the edges. Normalized axes fit the clear center to the viewport's aspect.
float veiledPeripheralMask(vec2 fragmentPx, vec4 viewportPx, float innerRadius, float outerRadius) {
    vec2 screenUv = (fragmentPx - viewportPx.xy) / viewportPx.zw;
    vec2 centered = screenUv * 2.0 - 1.0;
    return smoothstep(innerRadius, outerRadius, length(centered));
}

// Fades a wall fragment by its distance from the physical body's box, independently of the camera.
float veiledBoundaryProximity(vec3 surfaceLocal, vec3 bodyMinLocal, vec3 bodyMaxLocal, float nearDistance, float farDistance) {
    vec3 gap = max(max(bodyMinLocal - surfaceLocal, surfaceLocal - bodyMaxLocal), vec3(0.0));
    return 1.0 - smoothstep(nearDistance, farDistance, length(gap));
}
#endif
