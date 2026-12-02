#ifndef VEILED_REFLECTION_HISTORY_GLSL
#define VEILED_REFLECTION_HISTORY_GLSL

bool reprojectPlanarReflection(vec3 normal, vec4 path, vec2 previousJitter, out vec2 previousUv,
        out float receiverDepth, out float virtualDepth, out float previousPlaneOffset) {
    if (veiledCameraDelta.w != 1.0) return false;

    vec3 previousVirtual = (gbufferPreviousModelView * vec4(path.xyz + veiledCameraDelta.xyz, 1.0)).xyz;
    vec3 previousNormal = mat3(gbufferPreviousModelView) * normal;
    float towardPlane = dot(previousNormal, previousVirtual);
    if (towardPlane >= -1e-5) return false;

    previousPlaneOffset = path.w + dot(normal, veiledCameraDelta.xyz);
    float viewPlaneOffset = previousPlaneOffset + dot(previousNormal, gbufferPreviousModelView[3].xyz);
    float intersection = viewPlaneOffset / towardPlane;
    if (!(intersection > 0.0 && intersection < 1.0)) return false;

    virtualDepth = -previousVirtual.z;
    receiverDepth = intersection * virtualDepth;
    return virtualDepth > 0.0
        && historyUv(gbufferPreviousProjection * vec4(previousVirtual, 1.0), previousJitter, previousUv);
}

#endif
