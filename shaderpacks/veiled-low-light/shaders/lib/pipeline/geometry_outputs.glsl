#if defined(VEILED_TAA_ACTIVE) && (defined(VEILED_PRIMARY_CONTACTS) || defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE))
/* RENDERTARGETS: 0,1,9,11 */
#define DIRECT_OUTPUT 1
#define METADATA_OUTPUT 2
#define REACTIVE_OUTPUT 3
#elif defined(VEILED_TAA_ACTIVE)
/* RENDERTARGETS: 0,9,11 */
#define METADATA_OUTPUT 1
#define REACTIVE_OUTPUT 2
#elif defined(VEILED_PRIMARY_CONTACTS) || defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE)
/* RENDERTARGETS: 0,1,9 */
#define DIRECT_OUTPUT 1
#define METADATA_OUTPUT 2
#elif defined(VEILED_SURFACE_GUIDE)
/* RENDERTARGETS: 0,9 */
#define METADATA_OUTPUT 1
#else
/* RENDERTARGETS: 0 */
#endif

void writeGeometryOutputs(vec4 scene, vec4 directContribution, vec4 metadata, float reactive) {
    gl_FragData[0] = scene;
#ifdef DIRECT_OUTPUT
    gl_FragData[DIRECT_OUTPUT] = directContribution;
#endif
#ifdef METADATA_OUTPUT
    gl_FragData[METADATA_OUTPUT] = metadata;
#endif
#ifdef REACTIVE_OUTPUT
    gl_FragData[REACTIVE_OUTPUT] = vec4(reactive);
#endif
}
