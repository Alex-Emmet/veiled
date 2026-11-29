#ifndef VEILED_SHADOW_BIAS_GLSL
#define VEILED_SHADOW_BIAS_GLSL

float shadowWorldTexel(vec2 uv) {
    vec2 raw;
    if (!unwarpShadowNdc(uv * 2.0 - 1.0, raw)) return 0.0;

    vec2 extent = vec2(textureSize(shadowtex0, 0));
    vec2 projection = abs(vec2(shadowProjection[0][0], shadowProjection[1][1]));
    float footprint = 0.0;
    for (int axis = 0; axis < 2; ++axis) {
        for (int signIndex = -1; signIndex <= 1; signIndex += 2) {
            vec2 offset = (axis == 0 ? vec2(1.0, 0.0) : vec2(0.0, 1.0)) * float(signIndex);
            vec2 neighbor;
            if (!unwarpShadowNdc((uv + offset / extent) * 2.0 - 1.0, neighbor)) return 0.0;
            footprint = max(footprint, length((neighbor - raw) / projection));
        }
    }
    return footprint;
}

vec3 shadowFaceInset(vec3 towardCenter, vec3 normal, float texel,
        vec3 dx, vec3 dy, vec3 shadowDx, vec3 shadowDy) {
    float planeOffset = dot(towardCenter, normal);
    if (abs(planeOffset + 0.5) > 0.015 || max(max(abs(normal.x), abs(normal.y)), abs(normal.z)) < 0.999) {
        return vec3(0.0);
    }

    vec3 tangent = towardCenter - normal * planeOffset;
    float edge = max(max(abs(tangent.x), abs(tangent.y)), abs(tangent.z));
    float inset = min(0.03, 0.35 * texel) * smoothstep(0.43, 0.50, edge);
    vec3 shift = tangent * min(inset / max(length(tangent), 1e-6), 1.0);
    float xx = dot(dx, dx);
    float xy = dot(dx, dy);
    float yy = dot(dy, dy);
    float determinant = xx * yy - xy * xy;
    if (determinant <= 1e-5 * xx * yy) return vec3(0.0);

    float x = dot(shift, dx);
    float y = dot(shift, dy);
    return (shadowDx * (yy * x - xy * y) + shadowDy * (xx * y - xy * x)) / determinant;
}

#endif
