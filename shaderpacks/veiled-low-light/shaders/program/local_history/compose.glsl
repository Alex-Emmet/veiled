/* RENDERTARGETS: 0,11,27 */
layout(location = 0) out vec4 sceneOut;
layout(location = 1) out float reactiveOut;
layout(location = 2) out vec4 carriedLocalOut;

#include "/lib/lighting/local_history.glsl"
#define HAS_SURFACE_NORMAL
#include "/lib/lighting/surface.glsl"
#include "/lib/lpv/lantern_sources.glsl"

uniform sampler2D colortex0;
uniform sampler2D colortex11;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    sceneOut = texelFetch(colortex0, pixel, 0);
    reactiveOut = texelFetch(colortex11, pixel, 0).r;
    carriedLocalOut = vec4(0.0);
    if (!veiledLocalHistoryView()) return;

    ivec2 extent = textureSize(colortex26, 0);
    OpaqueLocalReceiver receiver;
    if (!veiledLoadLocalReceiver(pixel, extent, receiver)) return;

    vec4 raw = texelFetch(colortex27, pixel, 0);
    uint flags = uint(raw.a);
    bool complete = (flags & localDirectComplete) != 0u;
    float coverage = complete ? smoothstep(directFadeStart, directFadeEnd,
        directCoverageMargin(receiver.point + receiver.geometricNormal * lightReceiverOffset)) : 0.0;
    vec4 history = texelFetch(colortex28, pixel, 0);
    float age = veiledLocalHistoryAge(history.a);
    bool trusted = (flags & localHistoryTrusted) != 0u && finiteVector(history)
        && age >= 1.0 && age <= float(VEILED_LOCAL_HISTORY_MAX_AGE);
    vec3 nearRadiance = coverage * (trusted ? history.rgb : raw.rgb);
    carriedLocalOut = vec4(nearRadiance, coverage);
    vec3 lightingPoint = receiver.point + receiver.geometricNormal * lightReceiverOffset;
    vec3 secondary = veiledCoveredSecondaryLight(lightingPoint, coverage);
    DirectLightEvaluation current = DirectLightEvaluation(vec3(0.0), vec3(0.0), secondary, coverage, 0u, 0u);
    vec4 volume;
    vec3 currentDiffuse = veiledComposeBlockLight(current, vec2(receiver.blockLight, 0.0),
        receiver.point, receiver.geometricNormal, receiver.shadingNormal, false, volume);
    uint analyticHands = coverage > 0.0 ? veiledAnalyticLanternHands() : 0u;
    sceneOut.rgb += nearRadiance + receiver.albedoAo.rgb * (receiver.albedoAo.a * currentDiffuse
        + heldIrradiance(receiver.positionView, coverage, analyticHands));
    if (veiledSecondaryUnstable
            || (flags & (localActorIncomplete | localActorReactive | VEILED_LOCAL_HISTORY_RAW_RANGE_REJECTED)) != 0u) reactiveOut = 1.0;
}
