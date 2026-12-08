#include "/lib/lpv/secondary_publication.glsl"

shared float workgroupMaximum[64];

void reduceSecondaryMaximum(float value, int field) {
    uint thread = gl_LocalInvocationIndex;
    workgroupMaximum[thread] = value;
    barrier();
    for (uint stride = 32u; stride > 0u; stride /= 2u) {
        if (thread < stride) workgroupMaximum[thread] = max(workgroupMaximum[thread], workgroupMaximum[thread + stride]);
        barrier();
    }
    if (thread == 0u) {
        imageAtomicMax(veiledDirectStatus, ivec2(field, secondaryWorkRow), floatBitsToUint(workgroupMaximum[0]));
    }
}

float secondaryMaximum(vec3 value) {
    if (any(isnan(value)) || any(isinf(value))) {
        flagDirectStatus(directInvalidNumeric);
        return 0.0;
    }
    return max(max(value.x, value.y), value.z);
}
