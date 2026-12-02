#ifndef VEILED_ATMOSPHERE_SAMPLING_GLSL
#define VEILED_ATMOSPHERE_SAMPLING_GLSL

bool atmosphereAxisFits(int fullSize, int lowSize) {
    if (lowSize <= 0 || lowSize > fullSize) return false;
    if (fullSize == lowSize) return true;
    // Both mapping numerators are bounded by fullSize * lowSize.
    return uint(lowSize) <= 0xffffffffu / uint(fullSize);
}

bool atmosphereSamplingFits(ivec2 fullExtent, ivec2 lowExtent) {
#ifdef VEILED_FULL_SIZE_TARGETS
    if (any(notEqual(fullExtent, lowExtent))) return false;
#endif
    return atmosphereAxisFits(fullExtent.x, lowExtent.x)
        && atmosphereAxisFits(fullExtent.y, lowExtent.y);
}
int atmosphereSourceIndex(int index, int fullSize, int lowSize) {
    if (fullSize == lowSize) return index;
    uint numerator = uint(index) * uint(fullSize) + uint(fullSize / 2);
    return int(numerator / uint(lowSize));
}

ivec2 atmosphereSourcePixel(
    ivec2 lowPixel, ivec2 fullExtent, ivec2 lowExtent
) {
    return ivec2(
        atmosphereSourceIndex(lowPixel.x, fullExtent.x, lowExtent.x),
        atmosphereSourceIndex(lowPixel.y, fullExtent.y, lowExtent.y)
    );
}

struct AtmosphereAxis {
    int lower;
    int upper;
    float fraction;
};

AtmosphereAxis atmosphereAxis(int pixel, int fullSize, int lowSize) {
    if (fullSize == lowSize) return AtmosphereAxis(pixel, pixel, 0.0);

    int first = atmosphereSourceIndex(0, fullSize, lowSize);
    int last = atmosphereSourceIndex(lowSize - 1, fullSize, lowSize);
    if (pixel <= first) return AtmosphereAxis(0, 0, 0.0);
    if (pixel >= last) {
        return AtmosphereAxis(lowSize - 1, lowSize - 1, 0.0);
    }

    // The edge checks guarantee a nonnegative numerator.
    uint numerator = (uint(pixel) + 1u) * uint(lowSize)
        - 1u - uint(fullSize / 2);
    int lower = int(numerator / uint(fullSize));
    int upper = lower + 1;
    int a = atmosphereSourceIndex(lower, fullSize, lowSize);
    int b = atmosphereSourceIndex(upper, fullSize, lowSize);
    float fraction = float(pixel - a) / float(b - a);
    return AtmosphereAxis(lower, upper, fraction);
}

#endif
