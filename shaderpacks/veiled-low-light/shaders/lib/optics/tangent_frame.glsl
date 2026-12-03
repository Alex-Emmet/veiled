#ifndef VEILED_TANGENT_FRAME_GLSL
#define VEILED_TANGENT_FRAME_GLSL

vec4 veiledTangentFrame(vec3 normal, vec3 edgeU, vec3 edgeV, vec2 uvU, vec2 uvV) {
    float determinant = uvU.x * uvV.y - uvU.y * uvV.x;
    if (!(abs(determinant) >= 1e-14)) return vec4(0.0);

    vec3 tangent = (edgeU * uvV.y - edgeV * uvU.y) / determinant;
    vec3 bitangent = (edgeV * uvU.x - edgeU * uvV.x) / determinant;
    tangent -= normal * dot(normal, tangent);
    vec2 lengths = vec2(dot(tangent, tangent), dot(bitangent, bitangent));
    if (!all(greaterThanEqual(lengths, vec2(1e-12))) || any(isinf(lengths))) return vec4(0.0);

    tangent = normalize(tangent);
    float handedness = dot(cross(normal, tangent), bitangent);
    if (!(abs(handedness) >= 1e-6)) return vec4(0.0);
    return vec4(tangent, sign(handedness));
}

vec3 veiledMappedNormal(vec3 normal, vec4 frame, vec2 xy) {
    if (frame.w == 0.0) return normal;
    vec3 bitangent = frame.w * cross(normal, frame.xyz);
    return normalize(xy.x * frame.xyz + xy.y * bitangent
        + sqrt(max(1.0 - dot(xy, xy), 1e-6)) * normal);
}

#endif
