#ifndef VEILED_LPV_INTERVAL_GLSL
#define VEILED_LPV_INTERVAL_GLSL

struct RadianceInterval {
    vec3 lower;
    vec3 upper;
};

bool validSecondaryNumber(vec3 value) {
    return !any(isnan(value)) && !any(isinf(value)) && all(greaterThanEqual(value, vec3(0.0)));
}

vec3 lowerSecondaryBound(vec3 value) {
    uvec3 bits = max(floatBitsToUint(value), uvec3(1u));
    return mix(uintBitsToFloat(bits - 1u), vec3(0.0), lessThanEqual(value, vec3(secondaryMinNormal)));
}

vec3 upperSecondaryBound(vec3 value) {
    uvec3 bits = floatBitsToUint(abs(value));
    return max(uintBitsToFloat(min(bits, uvec3(0x7f7fffffu)) + 1u), vec3(secondaryMinNormal));
}

bool validSecondaryInterval(RadianceInterval interval) {
    return validSecondaryNumber(interval.lower) && validSecondaryNumber(interval.upper)
        && all(lessThanEqual(interval.lower, interval.upper));
}

bool validStoredSecondaryInterval(vec4 stored) {
    return validSecondaryNumber(stored.rgb) && stored.a >= 0.0 && !isinf(stored.a);
}

RadianceInterval unpackSecondaryInterval(vec4 stored) {
    precise vec3 lower = max(stored.rgb - stored.a, vec3(0.0));
    precise vec3 upper = stored.rgb + stored.a;
    return RadianceInterval(lowerSecondaryBound(lower), upperSecondaryBound(upper));
}

bool readBoundedSecondaryInterval(vec4 stored, float bound, out RadianceInterval value) {
    if (!validStoredSecondaryInterval(stored)) return false;
    value = unpackSecondaryInterval(stored);
    if (!validSecondaryInterval(value)) return false;
    value.lower = min(value.lower, vec3(bound));
    value.upper = min(value.upper, vec3(bound));
    return true;
}

vec3 positiveSecondaryDifferenceUpper(vec3 a, vec3 b) {
    precise vec3 difference = max(a - b, vec3(0.0));
    return mix(vec3(0.0), upperSecondaryBound(difference), greaterThan(a, b));
}

bool secondaryRepairInflation(float violation, out float inflation) {
    inflation = 0.0;
    if (!validSecondaryNumber(vec3(violation))) return false;
    if (violation == 0.0) return true;

    float q = VEILED_SECONDARY_CONTRACTION_UPPER;
    precise float gap = 1.0 - q;
    float gapLower = lowerSecondaryBound(vec3(gap)).x;
    if (gapLower <= 0.0) return false;

    float reciprocalUpper = uintBitsToFloat(VEILED_SECONDARY_REPAIR_RECIPROCAL_BITS);
    precise float product = violation * reciprocalUpper;
    inflation = upperSecondaryBound(vec3(product)).x;
    if (!validSecondaryNumber(vec3(product)) || !validSecondaryNumber(vec3(inflation))) return false;

    precise float covered = inflation * gapLower;
    return lowerSecondaryBound(vec3(covered)).x >= violation;
}

vec4 packSecondaryInterval(RadianceInterval interval) {
    if (all(equal(interval.upper, vec3(0.0)))) return vec4(0.0);

    precise vec3 midpoint = interval.lower + 0.5 * (interval.upper - interval.lower);
    vec3 center = secondaryStoredValue(midpoint);
    precise vec3 error = max(center - interval.lower, interval.upper - center);
    vec3 radius = upperSecondaryBound(error);
    return vec4(center, max(radius.x, max(radius.y, radius.z)));
}

void addSecondaryIntervalProduct(inout RadianceInterval sum, vec3 coefficientLower,
        vec3 coefficientUpper, RadianceInterval donor) {
    precise vec3 lowProduct = coefficientLower * donor.lower;
    precise vec3 highProduct = coefficientUpper * donor.upper;
    precise vec3 lowSum = sum.lower + lowerSecondaryBound(lowProduct);
    precise vec3 highSum = sum.upper + upperSecondaryBound(highProduct);
    sum.lower = lowerSecondaryBound(lowSum);
    sum.upper = upperSecondaryBound(highSum);
}

#endif
