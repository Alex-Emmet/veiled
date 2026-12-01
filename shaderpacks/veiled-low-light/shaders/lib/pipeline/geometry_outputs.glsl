#if defined(VEILED_TAA_ACTIVE) && (defined(VEILED_PRIMARY_CONTACTS) || defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE))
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
#elif defined(VEILED_PRIMARY_CONTACTS) || defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE)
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

void writeGeometryOutputs(vec4 scene, vec4 directContribution, vec4 metadata, float reactive, vec4 motion) {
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
}
