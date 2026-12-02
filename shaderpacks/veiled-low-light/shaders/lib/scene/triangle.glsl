#ifndef VEILED_SCENE_TRIANGLE_GLSL
#define VEILED_SCENE_TRIANGLE_GLSL

float veiledTriangleEdge(vec2 a, vec2 b) {
    // Evaluate the shared edge in the same order for either triangle.
    bool reverseOrder = a.x > b.x || (a.x == b.x && a.y > b.y);
    vec2 first = reverseOrder ? b : a;
    vec2 second = reverseOrder ? a : b;
    float edge = first.x * second.y - first.y * second.x;
    return reverseOrder ? -edge : edge;
}

bool veiledSceneTriangle(vec3 origin, vec3 direction, vec3 a, vec3 b, vec3 c, bool cull,
        out float distance, out vec3 barycentric, out vec3 normal) {
    vec3 magnitude = abs(direction);
    int z = magnitude.x > max(magnitude.y, magnitude.z) ? 0 : (magnitude.y > magnitude.z ? 1 : 2);
    if (magnitude[z] == 0.0) return false;
    int x = (z + 1) % 3;
    int y = (z + 2) % 3;
    if (direction[z] < 0.0) {
        int swap = x;
        x = y;
        y = swap;
    }

    a -= origin;
    b -= origin;
    c -= origin;
    vec2 shear = vec2(direction[x], direction[y]) / direction[z];
    vec2 sa = vec2(a[x], a[y]) - shear * a[z];
    vec2 sb = vec2(b[x], b[y]) - shear * b[z];
    vec2 sc = vec2(c[x], c[y]) - shear * c[z];
    float ea = veiledTriangleEdge(sb, sc);
    float eb = veiledTriangleEdge(sc, sa);
    float ec = veiledTriangleEdge(sa, sb);
    if (min(ea, min(eb, ec)) < 0.0 && max(ea, max(eb, ec)) > 0.0) return false;
    float determinant = ea + eb + ec;
    if (determinant == 0.0 || (cull && determinant > 0.0)) return false;

    barycentric = vec3(ea, eb, ec) / determinant;
    distance = dot(barycentric, vec3(a[z], b[z], c[z])) / direction[z];
    normal = normalize(cross(b - a, c - a)) * -sign(determinant);
    return true;
}

#endif
