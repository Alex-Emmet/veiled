#ifndef VEILED_LPV_ACTOR_SHADOW_GLSL
#define VEILED_LPV_ACTOR_SHADOW_GLSL

#include "/lib/scene/actors.glsl"

const float actorShadowStart = 0.002;
int veiledActorShadowWork = ACTOR_SHADOW_WORK;
bool veiledActorShadowReactive = false;
#if VEILED_RENDER_DEBUG == 35
uvec3 veiledActorShadowSamples = uvec3(0u);
#endif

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

void veiledResolveActorShadow(vec3 origin, DirectLightSample incident, DirectLightReceiver surface,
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
        if (veiledActorShadowWork > 0) {
            status = veiledTraceActors(origin, incident.directionToSource, actorShadowStart,
                incident.distance, 0.0, 0.0, true, veiledActorShadowWork).status;
        }
    }
    if (status == VEILED_TRACE_HIT) {
        veiledActorShadowReactive = true;
        return;
    }
    if (status != VEILED_TRACE_CLEAR_SEGMENT) veiledActorShadowIncomplete(status);
    veiledAccumulateDirectSample(incident, surface, status == VEILED_TRACE_CLEAR_SEGMENT, direct);
}

#endif
