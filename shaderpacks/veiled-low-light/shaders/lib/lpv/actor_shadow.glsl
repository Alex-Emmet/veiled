#ifndef VEILED_LPV_ACTOR_SHADOW_GLSL
#define VEILED_LPV_ACTOR_SHADOW_GLSL

#include "/lib/scene/actors.glsl"

uniform bool veiledActorShadowHistoryStable;

const float actorShadowStart = 0.002;
uint veiledUsedActorShadowScopes = 0u;
bool veiledActorShadowReactive = false;
#if VEILED_RENDER_DEBUG == 35
uvec3 veiledActorShadowSamples = uvec3(0u);
#endif

int veiledActorWorkShare(int total, int parts, int rank) {
    return total / parts + int(rank < total % parts);
}

int veiledActorQueryWork(int reflectionBounce) {
    int rank = reflectionBounce + 1;
    if (rank < 0 || rank >= 32) return 0;
    uint mask = 1u << uint(rank);
    if ((veiledUsedActorShadowScopes & mask) != 0u) return 0;
    veiledUsedActorShadowScopes |= mask;
#ifdef VEILED_REFLECTIONS_ACTIVE
    const int reflected = ACTOR_SHADOW_WORK / 4;
    if (rank == 0) return ACTOR_SHADOW_WORK - reflected;
    if (reflectionBounce < REFLECTION_DEPTH) return veiledActorWorkShare(reflected, REFLECTION_DEPTH, reflectionBounce);
#else
    if (rank == 0) return ACTOR_SHADOW_WORK;
#endif
    return 0;
}

void veiledActorShadowIncomplete(uint status) {
    veiledActorShadowReactive = true;
    if (status == VEILED_TRACE_BUDGET) {
#if VEILED_RENDER_DEBUG == 35
        veiledActorShadowSamples.g++;
#endif
        recordDirectWorkLimit(directLimitActors);
        veiledActorShadowFlags |= directWorkExhausted;
    } else {
#if VEILED_RENDER_DEBUG == 35
        veiledActorShadowSamples.b++;
#endif
        veiledActorShadowFlags |= directActorUnavailable;
    }
}

void veiledResolveActorShadow(vec3 origin, DirectLightSample incident, DirectLightReceiver surface, bool historyEligible, inout int work,
        inout DirectLightingResult direct) {
    vec3 weight = incident.incidentWeight * max(veiledDirectReceiverCosine(surface.shadingNormal, incident.directionToSource), 0.0);
    if (all(lessThanEqual(weight, vec3(0.0))) || incident.distance <= actorShadowStart) {
        veiledAccumulateDirectSample(incident, surface, true, direct);
        return;
    }
#if VEILED_RENDER_DEBUG == 35
    veiledActorShadowSamples.r++;
#endif

    uint status = VEILED_TRACE_UNKNOWN;
    if (veiledTraceSceneReady) {
        status = VEILED_TRACE_BUDGET;
        if (work > 0) {
            status = veiledTraceActors(origin, incident.directionToSource, actorShadowStart,
                incident.distance, 0.0, 0.0, true, work).status;
        }
    }
    if (status == VEILED_TRACE_HIT) {
        if (!historyEligible) veiledActorShadowReactive = true;
        return;
    }
    if (status != VEILED_TRACE_CLEAR_SEGMENT) veiledActorShadowIncomplete(status);
    veiledAccumulateDirectSample(incident, surface, status == VEILED_TRACE_CLEAR_SEGMENT, direct);
}

#endif
