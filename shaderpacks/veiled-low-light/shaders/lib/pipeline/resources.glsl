#ifndef VEILED_RESOURCES_GLSL
#define VEILED_RESOURCES_GLSL

const int RGBA16F = 0x881A;
const int RGBA32F = 0x8814;
const int RG16F = 0x822F;
const int R16F = 0x822D;

const int colortex0Format = RGBA16F;
#if defined(DARK_ADAPTATION) || defined(VEILED_PERSISTENCE_ACTIVE)
const int colortex4Format = RGBA32F;
const bool colortex4Clear = false;
#endif
#ifdef LIGHT_GLARE
const int colortex5Format = RGBA16F;
#ifdef VEILED_FILTERED_BLOOM_ACTIVE
const int colortex18Format = RGBA16F;
const int colortex19Format = RGBA16F;
const int colortex20Format = RGBA16F;
const int colortex21Format = RGBA16F;
const int colortex22Format = RGBA16F;
const int colortex23Format = RGBA16F;
#endif
#endif
#ifdef VEILED_PERSISTENCE_ACTIVE
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
const int colortex6Format = RGBA32F;
#else
const int colortex6Format = RG16F;
#endif
const bool colortex6Clear = false;
#endif

#if defined(VEILED_VISIBLE_CLOUDS) || defined(VEILED_CLOUD_SHADOWS)
const int colortex10Format = R16F;
const bool colortex10Clear = false;
const int colortex17Format = RGBA32F;
const bool colortex17Clear = false;
#endif
#ifdef VEILED_CLOUD_SHADOWS
const int colortex8Format = R16F;
#endif
#ifdef VEILED_VISIBLE_CLOUDS
const int colortex12Format = RGBA16F;
const int colortex13Format = RGBA32F;
#ifdef VEILED_TAA_ACTIVE
const bool colortex12Clear = false;
const bool colortex13Clear = false;
#endif
#endif
#if defined(VEILED_FOG) || defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE)
const int colortex14Format = RGBA16F;
const int colortex15Format = RGBA32F;
#endif

#if defined(VEILED_SURFACE_GUIDE) || defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE)
const int colortex9Format = RGBA32F;
const vec4 colortex9ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
#endif
#if defined(VEILED_SURFACE_AUX)
const int colortex1Format = RGBA16F;
const vec4 colortex1ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
#endif
#ifdef VEILED_TAA_ACTIVE
const int colortex2Format = RGBA16F;
const bool colortex2Clear = false;
const int colortex3Format = RGBA32F;
const bool colortex3Clear = false;
const int colortex11Format = R16F;
const vec4 colortex11ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
const int colortex16Format = RGBA32F;
const bool colortex16Clear = false;
#endif
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
const int colortex24Format = RGBA32F;
const vec4 colortex24ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
#endif
#if defined(VEILED_REFLECTION_DENOISE_ACTIVE) || defined(VEILED_DIRECT_LIGHT_HISTORY_ACTIVE)
const int colortex25Format = RGBA16F;
const int colortex26Format = RGBA32F;
#if defined(VEILED_DIRECT_LIGHT_HISTORY_ACTIVE) && !defined(VEILED_REFLECTION_DENOISE_ACTIVE)
const int colortex27Format = RGBA16F;
#else
const int colortex27Format = RGBA32F;
#endif
const int colortex28Format = RGBA16F;
const int colortex29Format = RGBA32F;
const int colortex30Format = RGBA32F;
const int colortex31Format = RGBA32F;
const vec4 colortex25ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
const vec4 colortex26ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
const vec4 colortex27ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
const bool colortex28Clear = false;
const bool colortex29Clear = false;
const bool colortex30Clear = false;
const bool colortex31Clear = false;
#endif

#endif
