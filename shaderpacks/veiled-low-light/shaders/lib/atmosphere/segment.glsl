#ifndef VEILED_ATMOSPHERE_SEGMENT_GLSL
#define VEILED_ATMOSPHERE_SEGMENT_GLSL

#include "/lib/atmosphere/transfer.glsl"

struct MediumSegment {
    float opticalDepth;
    vec3 sourceRadiance;
    float signedShaftSource;
};

FogResult integrateMediumSegment(MediumSegment segment) {
    float tau = max(segment.opticalDepth, 0.0);
    float absorbed = absorbedFraction(tau);
    return FogResult(segment.sourceRadiance * absorbed, exp(-tau), segment.signedShaftSource * absorbed);
}

#endif
