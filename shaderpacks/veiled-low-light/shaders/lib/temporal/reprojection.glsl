#ifndef VEILED_TEMPORAL_REPROJECTION_GLSL
#define VEILED_TEMPORAL_REPROJECTION_GLSL

#include "/lib/pipeline/depth.glsl"
#include "/lib/atmosphere.glsl"

uniform mat4 gbufferPreviousModelView;
uniform mat4 gbufferPreviousProjection;
uniform vec4 veiledCameraDelta;

bool historyUv(vec4 clip, vec2 previousJitter, out vec2 previousUv) {
    if (!finiteVector(clip) || clip.w <= 0.0) return false;

    previousUv = clip.xy / clip.w * 0.5 + 0.5 + previousJitter;
    return all(greaterThanEqual(previousUv, vec2(0.0))) && all(lessThan(previousUv, vec2(1.0)));
}

bool reprojectStaticSurface(vec3 currentView, vec2 previousJitter, vec4 cameraDelta,
        out vec2 previousUv, out float previousDepth) {
    if (cameraDelta.w != 1.0) return false;

    vec4 relative = gbufferModelViewInverse * vec4(currentView, 1.0);
    relative.xyz += cameraDelta.xyz;
    vec4 oldView = gbufferPreviousModelView * relative;
    previousDepth = -oldView.z;
    return previousDepth > 0.0 && historyUv(gbufferPreviousProjection * oldView, previousJitter, previousUv);
}

bool reprojectStaticSurface(vec3 currentView, vec2 previousJitter, out vec2 previousUv, out float previousDepth) {
    return reprojectStaticSurface(currentView, previousJitter, veiledCameraDelta, previousUv, previousDepth);
}

bool reprojectSky(vec3 worldDirection, vec2 previousJitter, out vec2 previousUv) {
    vec3 oldView = mat3(gbufferPreviousModelView) * worldDirection;
    return historyUv(gbufferPreviousProjection * vec4(oldView, 0.0), previousJitter, previousUv);
}
#endif
