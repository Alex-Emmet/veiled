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
    return max(uintBitsToFloat(floatBitsToUint(max(value, vec3(0.0))) + 1u), vec3(secondaryMinNormal));
}

RadianceInterval unpackSecondaryInterval(vec4 stored, float bound) {
    precise vec3 lower = max(stored.rgb - stored.a, vec3(0.0));
    precise vec3 upper = stored.rgb + stored.a;
    return RadianceInterval(lowerSecondaryBound(lower), min(upperSecondaryBound(upper), vec3(bound)));
}

vec4 packSecondaryInterval(RadianceInterval interval) {
    precise vec3 center = interval.lower + 0.5 * (interval.upper - interval.lower);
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
