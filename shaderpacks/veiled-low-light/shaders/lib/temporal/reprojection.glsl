#include "/lib/pipeline/depth.glsl"

uniform mat4 gbufferModelViewInverse;
uniform mat4 gbufferPreviousModelView;
uniform mat4 gbufferPreviousProjection;
uniform vec3 cameraPosition;
uniform vec3 previousCameraPosition;

bool reprojectStaticSurface(vec3 currentView, vec2 previousJitter,
        out vec2 previousUv, out float previousDepth) {
    vec4 relative = gbufferModelViewInverse * vec4(currentView, 1.0);
    relative.xyz += cameraPosition - previousCameraPosition;
    vec4 oldView = gbufferPreviousModelView * relative;
    vec4 oldClip = gbufferPreviousProjection * oldView;
    if (!finiteVector(oldClip) || oldClip.w <= 0.0 || -oldView.z <= 0.0) return false;

    previousUv = oldClip.xy / oldClip.w * 0.5 + 0.5 + previousJitter;
    previousDepth = -oldView.z;
    return all(greaterThan(previousUv, vec2(0.0))) && all(lessThan(previousUv, vec2(1.0)));
}
