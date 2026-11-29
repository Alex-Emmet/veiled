#include "/lib/temporal/validation.glsl"

/* RENDERTARGETS: 16 */
layout(location = 0) out vec4 descriptor;

uniform sampler2D colortex0;

void main() {
    if (gl_FragCoord.x < 1.0) {
        descriptor = vec4(vec2(textureSize(colortex0, 0)), veiledTaaEpoch);
    } else {
        descriptor = vec4(taaCurrentJitterUv(), float(frameCounter), float(taaActiveView()));
    }
}
