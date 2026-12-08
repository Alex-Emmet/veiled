#ifndef VEILED_SCENE_WATER_GLSL
#define VEILED_SCENE_WATER_GLSL

// Minecraft and Sodium inset the emitted fluid sides and exposed top by one milliblock.
const float veiledWaterGeometryInset = 0.001;
const float veiledWaterBoundaryTolerance = 0.00001;

uint veiledWaterHeight(uint data) {
    return (data >> VEILED_SCENE_WATER_HEIGHT_SHIFT) & VEILED_SCENE_WATER_HEIGHT_MASK;
}

uint veiledWaterFaces(uint data) {
    uint sides = (data >> VEILED_SCENE_WATER_SIDE_SHIFT) & VEILED_SCENE_WATER_SIDE_MASK;
    return sides | (veiledWaterHeight(data) < 9u ? 2u : 0u);
}

void veiledWaterBounds(uint data, out vec3 lower, out vec3 upper) {
    uint faces = veiledWaterFaces(data);
    lower = vec3((faces & 16u) != 0u ? veiledWaterGeometryInset : 0.0, 0.0,
        (faces & 4u) != 0u ? veiledWaterGeometryInset : 0.0);
    upper = vec3((faces & 32u) != 0u ? 1.0 - veiledWaterGeometryInset : 1.0,
        min(1.0, float(veiledWaterHeight(data)) / 9.0 - veiledWaterGeometryInset),
        (faces & 8u) != 0u ? 1.0 - veiledWaterGeometryInset : 1.0);
    if ((faces & 2u) == 0u) upper.y = 1.0;
}

bool veiledWaterContains(vec3 point, vec3 lower, vec3 upper) {
    // DDA already selects the cell. Only classify against rendered planes within it.
    return (lower.x == 0.0 || point.x >= lower.x) && (lower.z == 0.0 || point.z >= lower.z)
        && (upper.x == 1.0 || point.x <= upper.x) && (upper.y == 1.0 || point.y <= upper.y)
        && (upper.z == 1.0 || point.z <= upper.z);
}

int veiledWaterAxis(int face) {
    return face == 1 ? 1 : face < 4 ? 2 : 0;
}

bool veiledWaterFaceInterior(vec3 point, vec3 lower, vec3 upper, int axis, float tolerance) {
    for (int other = 0; other < 3; ++other) {
        if (other != axis && (point[other] <= lower[other] + tolerance || point[other] >= upper[other] - tolerance))
            return false;
    }
    return true;
}

bool veiledWaterBoundary(uint data, vec3 origin, vec3 direction, vec3 lower, vec3 upper, float start,
        float end, out float distance, out vec3 outward) {
    distance = end;
    outward = vec3(0.0);
    bool found = false;
    uint faces = veiledWaterFaces(data);
    for (int face = 1; face <= 5; ++face) {
        if ((faces & (1u << face)) == 0u) continue;
        int axis = veiledWaterAxis(face);
        float side = face % 2 == 0 ? -1.0 : 1.0;
        float plane = side > 0.0 ? upper[axis] : lower[axis];
        if (direction[axis] == 0.0) {
            vec3 point = origin + direction * start;
            if (abs(point[axis] - plane) <= veiledWaterBoundaryTolerance
                    && veiledWaterFaceInterior(point, lower, upper, axis, -veiledWaterBoundaryTolerance)) {
                distance = start;
                outward = vec3(0.0);
                return true;
            }
            continue;
        }
        float crossing = (plane - origin[axis]) / direction[axis];
        if (crossing < start - veiledWaterBoundaryTolerance || crossing > distance) continue;

        vec3 point = origin + direction * crossing;
        if (any(lessThan(point, lower - veiledWaterBoundaryTolerance))
                || any(greaterThan(point, upper + veiledWaterBoundaryTolerance))) continue;

        found = true;
        distance = max(start, crossing);
        outward = vec3(0.0);
        if (crossing > start + veiledWaterBoundaryTolerance
                && veiledWaterFaceInterior(point, lower, upper, axis, veiledWaterBoundaryTolerance)) outward[axis] = side;
    }
    return found;
}

bool veiledRasterWaterNormal(vec3 playerPoint, vec3 normal, vec3 incident, uint material, uint medium, out vec3 outward) {
    outward = vec3(0.0);
    if (!opticalBaselineDescriptorMatches()) return false;
    bool leavingWater = medium == VEILED_SCENE_MEDIUM_WATER;
    vec3 towardAir = ((dot(incident, normal) > 0.0) == leavingWater) ? normal : -normal;
    ivec3 aligned = ivec3(round(towardAir));
    if (dot(vec3(aligned), towardAir) < 0.999 || dot(abs(vec3(aligned)), vec3(1.0)) != 1.0) return false;

    const float faceMargin = 0.02;
    vec3 surface = lpvPosition(playerPoint);
    ivec3 cell = ivec3(floor(surface - faceMargin * vec3(aligned)));
    if (!opticalCellKnown(cell) || opticalMaterialId(cell) != material) return false;
    uint data = opticalSceneCell(cell);
    if (veiledWaterHeight(data) == 0u) return false;
    int face = aligned.y > 0 ? 1 : aligned.z != 0 ? 2 + int(aligned.z > 0) : 4 + int(aligned.x > 0);
    if (aligned.y < 0 || (veiledWaterFaces(data) & (1u << face)) == 0u) return false;

    vec3 lower, upper;
    veiledWaterBounds(data, lower, upper);
    int axis = veiledWaterAxis(face);
    float plane = aligned[axis] > 0 ? upper[axis] : lower[axis];
    vec3 localSurface = surface - vec3(cell);
    if (abs(localSurface[axis] - plane) > 0.002
            || !veiledWaterFaceInterior(localSurface, lower, upper, axis, faceMargin)) return false;
    outward = vec3(aligned);
    return true;
}

#endif
