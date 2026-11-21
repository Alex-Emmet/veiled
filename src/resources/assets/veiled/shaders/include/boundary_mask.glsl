#ifndef VEILED_BOUNDARY_MASK_GLSL
#define VEILED_BOUNDARY_MASK_GLSL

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

// Straight alpha: the pipeline's blend state multiplies by alpha exactly once.
vec4 veiledBoundaryStraightColor(vec4 texel, vec4 tint, float proximity, float activation, float peripheral) {
    float alpha = texel.a * tint.a * clamp(proximity, 0.0, 1.0) * clamp(activation, 0.0, 1.0) * peripheral;
    return vec4(texel.rgb * tint.rgb, alpha);
}

#endif
