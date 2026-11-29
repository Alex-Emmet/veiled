vec3 clipHistory(vec3 history, vec3 low, vec3 high) {
    vec3 center = 0.5 * (low + high);
    vec3 radius = max(0.5 * (high - low), vec3(1e-6));
    vec3 displacement = history - center;
    vec3 scaled = abs(displacement) / radius;
    return center + displacement / max(1.0, max(scaled.x, max(scaled.y, scaled.z)));
}
