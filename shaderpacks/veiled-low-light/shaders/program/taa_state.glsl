#include "/lib/temporal/validation.glsl"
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
    } else {
#ifdef VEILED_VISIBLE_CLOUDS
        descriptor = vec4(veiledCloudShapeEpoch, float(worldDay), float(worldTime));
#else
        descriptor = vec4(0.0);
#endif
    }
}
