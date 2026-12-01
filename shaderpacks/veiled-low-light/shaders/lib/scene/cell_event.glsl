#ifndef VEILED_CELL_EVENT_GLSL
#define VEILED_CELL_EVENT_GLSL

ivec3 cellEventAxes(int mask) {
    return ivec3(mask & 1, (mask >> 1) & 1, (mask >> 2) & 1);
}

int cellEventMask(bvec3 axes) {
    return int(axes.x) + 2 * int(axes.y) + 4 * int(axes.z);
}

float cellEventTime(vec3 next) {
    return min(next.x, min(next.y, next.z));
}

float cellEventUpperTime(float crossing) {
    return uintBitsToFloat(floatBitsToUint(max(crossing, 0.0)) + 4u);
}

float cellEventLowerTime(float crossing) {
    uint bits = floatBitsToUint(max(crossing, 0.0));
    return uintBitsToFloat(bits - min(bits, 4u));
}

int cellEventCandidates(vec3 next, float crossing) {
    return cellEventMask(lessThanEqual(next, vec3(cellEventUpperTime(crossing))));
}

#endif
