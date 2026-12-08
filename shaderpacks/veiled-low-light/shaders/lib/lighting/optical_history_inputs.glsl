#ifndef VEILED_OPTICAL_HISTORY_INPUTS_GLSL
#define VEILED_OPTICAL_HISTORY_INPUTS_GLSL

uniform sampler2D colortex9;
uniform sampler2D colortex25;
uniform sampler2D colortex26;
uniform sampler2D colortex27;
uniform sampler2D colortex28;
uniform sampler2D colortex29;
uniform sampler2D colortex30;
uniform sampler2D colortex31;
uniform sampler2D depthtex1;

bool veiledLocalReceiverTag(float code) {
    return code >= float(VEILED_LOCAL_HISTORY_RECEIVER_BIT)
        && code <= float(VEILED_LOCAL_HISTORY_RECEIVER_BIT | VEILED_SCENE_ID_MASK) && code == floor(code);
}

float veiledLocalHistoryAge(float storedAge) {
#ifdef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
    return -storedAge;
#else
    return storedAge;
#endif
}

#endif
