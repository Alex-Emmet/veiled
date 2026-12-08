#ifndef VEILED_LOCAL_QUERY_GLSL
#define VEILED_LOCAL_QUERY_GLSL

#include "/lib/lpv/block_shadow.glsl"
#include "/lib/lpv/direct_publication.glsl"
#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#include "/lib/lpv/secondary_sample.glsl"
#endif

uint veiledDirectReceiverFlags = 0u;
#if VEILED_RENDER_DEBUG == 23
vec3 veiledDirectDebugIrradiance = vec3(0.0);
#endif
#if VEILED_RENDER_DEBUG == 24
vec3 veiledSecondaryDebugRadiance = vec3(0.0);
#endif

bool veiledSecondaryUnstable = false;

DirectLightEvaluation evaluateNearDirectLight(vec3 receiver, DirectLightReceiver surface, bool allowBoundedDiffuse,
        int actorScope, DirectSamplingPolicy sampling) {
    veiledActorShadowFlags = 0u;
    float coverage = smoothstep(directFadeStart, directFadeEnd, directCoverageMargin(receiver));
    bool published = directScenePublished(frameCounter);
#ifdef VEILED_ACTOR_BLOCKERS
    if (actorScope == directPrimaryActorScope && coverage > 0.0
            && (!published || !veiledActorShadowHistoryStable || readDirectStatus(directCutoutDependency) != 0u)) {
        veiledActorShadowReactive = true;
    }
#endif
    if (!published) {
        veiledDirectReceiverFlags = directGenerationMismatch;
        return DirectLightEvaluation(vec3(0.0), vec3(0.0), vec3(0.0), 0.0,
            veiledDirectReceiverFlags, veiledActorShadowFlags);
    }
    if (coverage <= 0.0) {
        veiledDirectReceiverFlags = directMissingBaseline;
        return DirectLightEvaluation(vec3(0.0), vec3(0.0), vec3(0.0), 0.0,
            veiledDirectReceiverFlags, veiledActorShadowFlags);
    }

    DirectLightingResult direct = evaluateDirectLighting(receiver, surface, actorScope, sampling);
    veiledDirectReceiverFlags = direct.flags;
#ifdef VEILED_ACTOR_BLOCKERS
    if ((direct.flags | direct.approximateFlags) != 0u) veiledActorShadowReactive = true;
#endif
    const bool reference = LPV_SIZE == VEILED_LPV_REFERENCE_SIZE;
    if (reference) veiledDirectReceiverFlags |= veiledActorShadowFlags;
    vec3 boundedIrradiance = vec3(0.0);
    bool bounded = !reference && direct.flags != 0u && allowBoundedDiffuse && surface.material.kind == 0
        && veiledBoundedDiffuse(direct, boundedIrradiance);
    if (direct.flags != 0u && !bounded) return DirectLightEvaluation(vec3(0.0), vec3(0.0), vec3(0.0), 0.0,
            veiledDirectReceiverFlags, veiledActorShadowFlags);
#if VEILED_RENDER_DEBUG == 26
    veiledDirectReceiverFlags = bounded ? VEILED_DIRECT_DIFFUSE_BOUNDED_FLAG : veiledDirectReceiverFlags | veiledActorShadowFlags;
#endif

    vec3 specular = bounded ? vec3(0.0) : (direct.specularRadiance + direct.actorFallbackSpecular) * coverage;
    vec3 irradiance = (bounded ? boundedIrradiance : direct.irradiance + direct.actorFallbackIrradiance) / veiledPi;
#if VEILED_RENDER_DEBUG == 23
    veiledDirectDebugIrradiance = irradiance;
#endif
    return DirectLightEvaluation(irradiance, specular, vec3(0.0), coverage, direct.flags, veiledActorShadowFlags);
}

vec3 veiledCoveredSecondaryLight(vec3 receiver, float coverage) {
    veiledSecondaryUnstable = false;
#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
    if (coverage > 0.0) {
        SecondarySample secondary = sampleSecondaryRadiance(receiver);
        veiledSecondaryUnstable = secondary.complete && !secondary.stable;
        if (secondary.complete) {
#if VEILED_RENDER_DEBUG == 24
            veiledSecondaryDebugRadiance = secondary.radiance;
#endif
            return secondary.radiance * coverage;
        }
    }
#endif
    return vec3(0.0);
}

DirectLightEvaluation evaluateDirectLightAtSurface(vec3 receiver, DirectLightReceiver surface, bool allowBoundedDiffuse,
        int actorScope, DirectSamplingPolicy sampling) {
    DirectLightEvaluation direct = evaluateNearDirectLight(receiver, surface, allowBoundedDiffuse, actorScope, sampling);
    direct.coveredIndirectOverPi = veiledCoveredSecondaryLight(receiver, direct.replacementWeight);
    return direct;
}

#endif
