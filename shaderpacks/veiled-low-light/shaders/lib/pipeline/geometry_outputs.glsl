#if defined(VEILED_DIRECT_LIGHT_HISTORY_ACTIVE) && !defined(VEILED_SHARED_OPTICAL_HISTORY_ACTIVE)
#ifdef VEILED_SURFACE_AUX
#if defined(VEILED_FORWARD_ALPHA) || defined(VEILED_FORWARD_ADDITIVE)
/* RENDERTARGETS: 0,1,9,11,24,27 */
#define LOCAL_CARRIED_OUTPUT 5
#else
/* RENDERTARGETS: 0,1,9,11,24,25,26,27 */
#define LOCAL_ALBEDO_OUTPUT 5
#define LOCAL_RECEIVER_OUTPUT 6
#define LOCAL_CARRIED_OUTPUT 7
#endif
#define DIRECT_OUTPUT 1
#define METADATA_OUTPUT 2
#define REACTIVE_OUTPUT 3
#define MOTION_OUTPUT 4
#else
#if defined(VEILED_FORWARD_ALPHA) || defined(VEILED_FORWARD_ADDITIVE)
/* RENDERTARGETS: 0,9,11,24,27 */
#define LOCAL_CARRIED_OUTPUT 4
#else
/* RENDERTARGETS: 0,9,11,24,25,26,27 */
#define LOCAL_ALBEDO_OUTPUT 4
#define LOCAL_RECEIVER_OUTPUT 5
#define LOCAL_CARRIED_OUTPUT 6
#endif
#define METADATA_OUTPUT 1
#define REACTIVE_OUTPUT 2
#define MOTION_OUTPUT 3
#endif
#elif defined(VEILED_REFLECTION_DENOISE_ACTIVE)
#if defined(VEILED_SURFACE_AUX)
#if defined(VEILED_FORWARD_ALPHA) || defined(VEILED_FORWARD_ADDITIVE)
/* RENDERTARGETS: 0,1,9,11,24,25 */
#else
/* RENDERTARGETS: 0,1,9,11,24,25,26,27 */
#endif
#define DIRECT_OUTPUT 1
#define METADATA_OUTPUT 2
#define REACTIVE_OUTPUT 3
#define MOTION_OUTPUT 4
#define REFLECTION_OUTPUT 5
#define REFLECTION_GUIDE_OUTPUT 6
#define REFLECTION_PATH_OUTPUT 7
#else
#if defined(VEILED_FORWARD_ALPHA) || defined(VEILED_FORWARD_ADDITIVE)
/* RENDERTARGETS: 0,9,11,24,25 */
#else
/* RENDERTARGETS: 0,9,11,24,25,26,27 */
#endif
#define METADATA_OUTPUT 1
#define REACTIVE_OUTPUT 2
#define MOTION_OUTPUT 3
#define REFLECTION_OUTPUT 4
#define REFLECTION_GUIDE_OUTPUT 5
#define REFLECTION_PATH_OUTPUT 6
#endif
#elif defined(VEILED_TAA_ACTIVE) && (defined(VEILED_SURFACE_AUX))
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
/* RENDERTARGETS: 0,1,9,11,24 */
#define MOTION_OUTPUT 4
#else
/* RENDERTARGETS: 0,1,9,11 */
#endif
#define DIRECT_OUTPUT 1
#define METADATA_OUTPUT 2
#define REACTIVE_OUTPUT 3
#elif defined(VEILED_TAA_ACTIVE)
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
/* RENDERTARGETS: 0,9,11,24 */
#define MOTION_OUTPUT 3
#else
/* RENDERTARGETS: 0,9,11 */
#endif
#define METADATA_OUTPUT 1
#define REACTIVE_OUTPUT 2
#elif defined(VEILED_SURFACE_AUX)
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
/* RENDERTARGETS: 0,1,9,24 */
#define MOTION_OUTPUT 3
#else
/* RENDERTARGETS: 0,1,9 */
#endif
#define DIRECT_OUTPUT 1
#define METADATA_OUTPUT 2
#elif defined(VEILED_SURFACE_GUIDE)
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
/* RENDERTARGETS: 0,9,24 */
#define MOTION_OUTPUT 2
#else
/* RENDERTARGETS: 0,9 */
#endif
#define METADATA_OUTPUT 1
#else
/* RENDERTARGETS: 0 */
#endif

void writeGeometryOutputs(vec4 scene, vec4 directContribution, vec4 metadata, float reactive, vec4 motion,
        vec4 reflection, vec4 reflectionGuide, vec4 reflectionPath, vec4 localAlbedo, vec4 localReceiver) {
    gl_FragData[0] = scene;
#ifdef DIRECT_OUTPUT
    gl_FragData[DIRECT_OUTPUT] = directContribution;
#endif
#ifdef METADATA_OUTPUT
    gl_FragData[METADATA_OUTPUT] = metadata;
#endif
#ifdef REACTIVE_OUTPUT
    // A front surface with its own guide replaces hidden reactivity.
    gl_FragData[REACTIVE_OUTPUT] = vec4(reactive, 0.0, 0.0, float(metadata.w != 0.0));
#endif
#ifdef MOTION_OUTPUT
    gl_FragData[MOTION_OUTPUT] = motion;
#endif
#ifdef LOCAL_ALBEDO_OUTPUT
    gl_FragData[LOCAL_ALBEDO_OUTPUT] = localAlbedo;
    gl_FragData[LOCAL_RECEIVER_OUTPUT] = localReceiver;
#endif
#ifdef LOCAL_CARRIED_OUTPUT
    gl_FragData[LOCAL_CARRIED_OUTPUT] = vec4(0.0, 0.0, 0.0, scene.a);
#endif
#ifdef REFLECTION_OUTPUT
#if defined(VEILED_FORWARD_ALPHA) || defined(VEILED_FORWARD_ADDITIVE)
    gl_FragData[REFLECTION_OUTPUT] = vec4(0.0, 0.0, 0.0, scene.a);
#else
#ifdef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
    bool local = localReceiver.x < 0.0;
    gl_FragData[REFLECTION_OUTPUT] = local ? localAlbedo : reflection;
    gl_FragData[REFLECTION_GUIDE_OUTPUT] = local ? localReceiver : reflectionGuide;
    gl_FragData[REFLECTION_PATH_OUTPUT] = local ? vec4(0.0) : reflectionPath;
#else
    gl_FragData[REFLECTION_OUTPUT] = reflection;
    gl_FragData[REFLECTION_GUIDE_OUTPUT] = reflectionGuide;
    gl_FragData[REFLECTION_PATH_OUTPUT] = reflectionPath;
#endif
#endif
#endif
}
