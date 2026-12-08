#include "/lib/temporal/validation.glsl"
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
#include "/lib/reflection/environment_descriptor.glsl"
#endif
#ifdef VEILED_VISIBLE_CLOUDS
#include "/lib/atmosphere.glsl"
#include "/lib/cloud/generation.glsl"
#endif

/* RENDERTARGETS: 16 */
layout(location = 0) out vec4 descriptor;

uniform sampler2D colortex0;

void main() {
    if (gl_FragCoord.x < 1.0) {
        descriptor = vec4(vec2(textureSize(colortex0, 0)), veiledTaaEpoch);
    } else if (gl_FragCoord.x < 2.0) {
        descriptor = vec4(taaCurrentJitterUv(), float(frameCounter), float(taaActiveView()));
    } else if (gl_FragCoord.x < 3.0) {
#ifdef VEILED_VISIBLE_CLOUDS
        descriptor = cloudHistoryClockValid(worldDay, worldTime)
            ? vec4(veiledCloudShapeEpoch, float(worldDay), float(worldTime)) : vec4(0.0, 0.0, 0.0, -1.0);
#else
        descriptor = vec4(0.0);
#endif
    } else {
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
        descriptor = veiledEnvironmentDescriptor(int(gl_FragCoord.x));
#else
        descriptor = vec4(0.0);
#endif
    }
}
