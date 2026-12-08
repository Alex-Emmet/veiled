/* RENDERTARGETS: 0,25 */
#include "/lib/temporal/jitter.glsl"
#include "/lib/reflection/sample_flags.glsl"
#include "/lib/lighting/optical_history_ready.glsl"

layout(location = 0) out vec4 scene;
layout(location = 1) out vec4 carried;

uniform sampler2D colortex0;
uniform sampler2D colortex25;
uniform sampler2D colortex28;
#ifdef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
uniform sampler2D colortex26;
uniform sampler2D colortex27;
#endif

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    scene = texelFetch(colortex0, pixel, 0);
    carried = vec4(0.0);
    if (!veiledOpticalHistoryTargetsReady || !taaActiveView()) return;

#ifdef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
    if (texelFetch(colortex26, pixel, 0).x < 0.0) {
        vec3 local = texelFetch(colortex27, pixel, 0).rgb;
        if (!any(isnan(local)) && !any(isinf(local))) carried.rgb = local;
        return;
    }
#endif
    vec4 raw = texelFetch(colortex25, pixel, 0);
    uint flags = veiledReflectionSampleFlags(raw.a);
    if ((flags & VEILED_REFLECTION_SAMPLE_COMPLETE) == 0u || any(isnan(raw.rgb)) || any(isinf(raw.rgb))) return;

    carried.rgb = raw.rgb;
    if ((flags & (VEILED_REFLECTION_HISTORY_ELIGIBLE | VEILED_REFLECTION_SPATIAL_ELIGIBLE)) != 0u) {
        vec4 estimate = texelFetch(colortex28, pixel, 0);
        if (estimate.a >= 1.0 && !any(isnan(estimate)) && !any(isinf(estimate))) carried.rgb = estimate.rgb;
    }
    scene.rgb += carried.rgb;
}
