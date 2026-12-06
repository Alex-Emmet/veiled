/* RENDERTARGETS: 27 */
layout(location = 0) out vec4 rawLocalOut;

#ifdef VEILED_ACTOR_SHADOWS_ACTIVE
#define VEILED_ACTOR_BLOCKERS
#endif
#define VEILED_READ_LOCAL_HISTORY
#include "/lib/lighting/local_history.glsl"
#include "/lib/lighting/local_query.glsl"

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
#ifdef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
    rawLocalOut = texelFetch(colortex27, pixel, 0);
#else
    rawLocalOut = vec4(0.0);
#endif
    if (!veiledLocalHistoryView()) return;

    ivec2 extent = textureSize(colortex26, 0);
    OpaqueLocalReceiver receiver;
    if (!veiledLoadLocalReceiver(pixel, extent, receiver)) return;

    ReflectionActorJournal journal = veiledLocalActorJournal();
    ReflectionDependencies region = veiledLocalDependencyRegion(receiver);
    OpaqueLocalHistory history;
    bool reuse = DIRECT_LIGHT_SAMPLES < 4 && veiledPreviousLocalHistory(receiver, extent, journal, region, history);
    uint phase = uint(frameCounter) + uint(pixel.x) * 17u + uint(pixel.y) * 11u;
    DirectSamplingPolicy sampling = veiledReceiverDirectSampling(reuse, phase);
    DirectLightReceiver surface = DirectLightReceiver(receiver.geometricNormal, receiver.shadingNormal,
        vec3(0.0), veiledPhysicalMaterial(0));
    vec3 lightingPoint = receiver.point + receiver.geometricNormal * lightReceiverOffset;
    DirectLightEvaluation direct = evaluateNearDirectLight(lightingPoint, surface, true, directPrimaryActorScope, sampling);
    if (reuse && (direct.flags != 0u || direct.actorFlags != 0u)) {
        reuse = false;
        direct = evaluateNearDirectLight(lightingPoint, surface, true, directPrimaryActorScope, veiledReferenceDirectSampling());
    }
    uint flags = reuse ? VEILED_LOCAL_HISTORY_REDUCED_SAMPLES : 0u;
#ifdef VEILED_ACTOR_BLOCKERS
    if (veiledActorShadowReactive) flags |= localActorReactive;
#endif
    if (direct.actorFlags != 0u) flags |= localActorIncomplete;
    vec3 raw = vec3(0.0);
    if (direct.replacementWeight > 0.0) {
        raw = receiver.albedoAo.rgb * receiver.albedoAo.a * direct.replacementDiffuseOverPi;
        bool finite = finiteVector(vec4(raw, 0.0));
        bool fitsHalf = finite && all(lessThanEqual(abs(raw), vec3(65504.0)));
#ifdef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
        bool fitsRawTarget = finite;
#else
        bool fitsRawTarget = fitsHalf;
#endif
        if (fitsRawTarget) {
            flags |= localDirectComplete;
            vec2 packedCells;
            if (direct.flags == 0u && direct.actorFlags == 0u && journal.complete && fitsHalf
                    && veiledEncodeLocalRegion(region, veiledLocalDependencyOrigin(), packedCells)) flags |= localHistoryTrusted;
        } else {
            if (finite) flags |= VEILED_LOCAL_HISTORY_RAW_RANGE_REJECTED;
            raw = vec3(0.0);
        }
    }
    rawLocalOut = vec4(raw, float(flags));
}
