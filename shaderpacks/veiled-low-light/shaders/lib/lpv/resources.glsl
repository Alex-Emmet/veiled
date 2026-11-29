#ifndef VEILED_LPV_RESOURCES_GLSL
#define VEILED_LPV_RESOURCES_GLSL

#include "/lib/lpv/catalogue.glsl"
#include "/lib/pipeline/host.glsl"

#ifndef VEILED_FRAME_COUNTER
#define VEILED_FRAME_COUNTER
uniform int frameCounter;
#endif
uniform vec2 veiledRenderEpoch;
uniform bool veiledInteractiveView;

#ifndef LPV_COMPUTE
uniform usampler3D veiledMaterialATex;
uniform usampler3D veiledMaterialBTex;
uniform sampler3D veiledLightATex;
uniform sampler3D veiledLightBTex;
uniform usampler2D veiledLpvStateATex;
uniform usampler2D veiledLpvStateBTex;
#endif

bool lpvWriteA() {
    return (frameCounter & 1) == 0;
}

uvec4 lpvIdentity(int frame) {
    return uvec4(uint(frame), uvec2(veiledRenderEpoch), uint(veiledInteractiveView));
}

bool lpvMatches(uvec4 identity, uvec4 origin, int frame) {
    return veiledHostCompatible() && veiledInteractiveView && any(notEqual(veiledRenderEpoch, vec2(0.0))) && frame >= 0
        && all(equal(identity, lpvIdentity(frame))) && origin.w == lpvMaterialStamp();
}

#endif
