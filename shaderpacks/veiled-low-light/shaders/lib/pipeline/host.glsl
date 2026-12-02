#ifndef VEILED_HOST_GLSL
#define VEILED_HOST_GLSL

#include "/lib/pipeline/generated_contract.glsl"

uniform int veiledRendererAbi;
uniform vec2 veiledRenderEpoch;
uniform bool veiledInteractiveView;

bool veiledHostCompatible() {
    return veiledRendererAbi == VEILED_EXPECTED_RENDERER_ABI;
}

#endif
