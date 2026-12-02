#ifndef VEILED_PIPELINE_FEATURES_GLSL
#define VEILED_PIPELINE_FEATURES_GLSL

#include "/lib/options.glsl"
#include "/lib/perception_options.glsl"
#include "/lib/pipeline/generated_contract.glsl"
#include "/lib/pipeline/generated_features.glsl"

#ifdef VEILED_BLOCK_SHADOWS_ACTIVE
#define VEILED_SECONDARY_LIGHT_ACTIVE
#endif

#ifdef DIRECTIONAL_LIGHTING
#ifdef VEILED_CELESTIAL_SHADOWS
#define VEILED_SURFACE_SHADOWS
#endif
#endif
#if defined(VEILED_SURFACE_SHADOWS) || (defined(VEILED_FOG) && defined(VEILED_FOG_SHADOWS))
#define VEILED_NEEDS_SHADOW_MAP
#endif

#if defined(VEILED_LPV_ACTIVE) || defined(VEILED_NEEDS_SHADOW_MAP)
#define VEILED_SEPARATE_AO
#endif

#if defined(VEILED_PRIMARY_CONTACTS) || defined(VEILED_ACTOR_AMBIENT_OCCLUSION_ACTIVE) || defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE)
#define VEILED_SURFACE_AUX
#endif

#if defined(VEILED_PRIMARY_CONTACTS) || defined(VEILED_ACTOR_AMBIENT_OCCLUSION_ACTIVE) || defined(VEILED_TAA_ACTIVE) || defined(VEILED_PERSISTENCE_ACTIVE)
#define VEILED_SURFACE_GUIDE
#endif

#if (VEILED_RENDER_DEBUG >= 1 && VEILED_RENDER_DEBUG <= 6) || VEILED_RENDER_DEBUG == 11 || VEILED_RENDER_DEBUG == 12
#define VEILED_SURFACE_DEBUG
#endif

#if (VEILED_RENDER_DEBUG >= 21 && VEILED_RENDER_DEBUG <= 26) || VEILED_RENDER_DEBUG >= 29
#define VEILED_LIGHTING_DEBUG
#endif

#endif
