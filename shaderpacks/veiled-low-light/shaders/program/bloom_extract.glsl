#include "/lib/color.glsl"
#include "/lib/pipeline/generated_runtime_parameters.glsl"

/* RENDERTARGETS: 18 */
layout(location = 0) out vec4 bloom;
uniform sampler2D colortex0;
uniform sampler2D colortex18;

vec4 extractBloom(vec4 scene, float gaze) {
    vec3 color = max(scene.rgb, vec3(0.0));
    float brightness = luminance(color);
    float threshold = veiledBloomThresholdValue() * mix(1.0, 0.45, gaze);
    float knee = veiledBloomKneeValue();
    float soft = clamp(brightness - threshold + knee, 0.0, 2.0 * knee);
    float excess = max(brightness - threshold, soft * soft / (4.0 * knee));
    float shaft = 0.0;
#ifdef VEILED_FOG
    float light = abs(scene.a);
    shaft = scene.a < 0.0
        ? 0.32 * light * smoothstep(0.0002, 0.005, light)
        : min(light, 1.0) * smoothstep(0.012, 0.15, light);
#endif
    return vec4(color * (excess / max(brightness, 1e-6)), shaft);
}

void main() {
    ivec2 extent = textureSize(colortex0, 0);
    vec2 footprint = vec2(extent) / vec2(textureSize(colortex18, 0));
    vec2 lo = (gl_FragCoord.xy - 0.5) * footprint;
    vec2 hi = min(lo + footprint, vec2(extent));
    ivec2 first = clamp(ivec2(floor(lo)), ivec2(0), extent - 1);
    ivec2 end = min(ivec2(ceil(hi)), extent);
    vec2 aspect = vec2(float(extent.x) / float(extent.y), 1.0);
    bloom = vec4(0.0);
    for (int y = first.y; y < end.y; ++y) {
        for (int x = first.x; x < end.x; ++x) {
            ivec2 pixel = ivec2(x, y);
            vec2 overlap = max(min(hi, vec2(pixel + 1)) - max(lo, vec2(pixel)), vec2(0.0));
            vec2 at = (vec2(pixel) + 0.5) / vec2(extent);
            float gaze = 1.0 - smoothstep(0.035, 0.24, length((at - 0.5) * aspect));
            bloom += overlap.x * overlap.y * extractBloom(texelFetch(colortex0, pixel, 0), gaze);
        }
    }
    bloom /= (hi.x - lo.x) * (hi.y - lo.y);
}
