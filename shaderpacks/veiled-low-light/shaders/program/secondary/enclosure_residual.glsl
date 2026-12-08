#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lpv/secondary_transport.glsl"
#include "/lib/lpv/secondary_reduce.glsl"

layout(local_size_x = 4, local_size_y = 4, local_size_z = 4) in;

void main() {
    if (!secondaryUsesIntervals()) return;

    ivec3 cell = ivec3(gl_GlobalInvocationID);
    float lowerViolation = 0.0;
    float upperViolation = 0.0;
    if (secondaryCellInSolveDomain(cell)) {
        float bound = secondaryFieldBound();
        RadianceInterval candidate, evaluated;
        bool valid = validSecondaryNumber(vec3(bound))
            && readBoundedSecondaryInterval(texelFetch(SECONDARY_INPUT, cell, 0), bound, candidate)
            && currentSecondaryImage(cell, bound, true, evaluated);
        if (valid) {
            vec3 lower = positiveSecondaryDifferenceUpper(candidate.lower, evaluated.lower);
            vec3 upper = positiveSecondaryDifferenceUpper(evaluated.upper, candidate.upper);
            valid = validSecondaryNumber(lower) && validSecondaryNumber(upper);
            if (valid) {
                lowerViolation = secondaryMaximum(lower);
                upperViolation = secondaryMaximum(upper);
            }
        }
        if (!valid) rejectSecondaryEnclosure();
    }
    reduceSecondaryMaximum(lowerViolation, directLowerViolation);
    barrier();
    reduceSecondaryMaximum(upperViolation, directUpperViolation);
    if (all(equal(cell, ivec3(0)))) writeLightingStatus(secondaryWorkRow, directResidualFrame, uint(frameCounter));
}
#endif
