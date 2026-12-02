#include "/lib/reflection/reconstruction.glsl"

layout(location = 0) out vec4 radianceOut;

void main() {
    radianceOut = vec4(0.0);
    if (!veiledReflectionTargetsReady) return;
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 extent = textureSize(colortex25, 0);
    vec4 center = texelFetch(colortex28, pixel, 0);
    radianceOut = center;
    vec4 guide = texelFetch(colortex26, pixel, 0);
    if (center.a < 1.0 || guide.w != roughReflection) return;

    vec3 point = reflectionViewPoint(pixel, extent);
    vec4 receiver = texelFetch(colortex9, pixel, 0);
    if (!finiteVector(receiver) || receiver.w != staticSurfacePolicy) return;
    vec3 normal = decodeOctNormal(receiver.xy);
    vec2 moments = texelFetch(colortex29, pixel, 0).xy;
    float variance = max(moments.y - moments.x * moments.x, 0.0);
    float centerLuminance = luminance(center.rgb);
    float sigma = max(3.0 * sqrt(variance), 0.005 + 0.25 * centerLuminance);
    vec3 color = center.rgb;
    float weights = 1.0;
    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            if (x == 0 && y == 0) continue;
            ivec2 tap = pixel + REFLECTION_STEP * ivec2(x, y);
            float distance, agreement;
            if (!sameRoughSurface(guide, point, normal, tap, extent, distance, agreement)) continue;

            vec4 value = texelFetch(colortex28, tap, 0);
            if (value.a < 1.0 || !finiteVector(value)) continue;
            float tent = (x == 0 || y == 0) ? 0.5 : 0.25;
            float delta = abs(luminance(value.rgb) - centerLuminance);
            float weight = tent * exp(-distance / 0.02 - (1.0 - agreement) / 0.05 - delta / sigma);
            color += weight * value.rgb;
            weights += weight;
        }
    }
    radianceOut = vec4(color / weights, center.a);
}
