#include "/lib/color.glsl"

/* RENDERTARGETS: 5 */
layout(location = 0) out vec4 glare;

uniform sampler2D colortex0;
uniform sampler2D colortex5;
in vec2 uv;

void main() {
    vec2 size = vec2(textureSize(colortex0, 0));
#ifdef VEILED_FULL_SIZE_GLARE
    vec2 glareExtent = size;
#else
    vec2 glareExtent = vec2(textureSize(colortex5, 0));
#endif
    vec2 aspect = vec2(size.x / size.y, 1.0);
    vec3 highlights = vec3(0.0);
    float shafts = 0.0;
    for (int y = -1; y <= 1; y += 2) {
        for (int x = -1; x <= 1; x += 2) {
            vec2 coord = uv + vec2(x, y) * (0.25 / glareExtent);
            vec4 sampleColor = textureLod(colortex0, coord, 0.0);
            float light = luminance(sampleColor.rgb);
            float gaze = 1.0 - smoothstep(0.035, 0.24, length((coord - 0.5) * aspect));
            float threshold = mix(0.72, 0.32, gaze);
            float highlight = smoothstep(0.0, 0.32, light - threshold) * min(max(light - threshold, 0.0), 5.0);
            highlights += sampleColor.rgb * (highlight / max(light, 0.001)) * (1.0 + 1.7 * gaze);
#ifdef VEILED_FOG
            float signedShaft = sampleColor.a;
#else
            const float signedShaft = 0.0;
#endif
            float shaftLight = abs(signedShaft);
            shafts += signedShaft < 0.0
                ? 0.32 * shaftLight * smoothstep(0.0002, 0.005, shaftLight)
                : min(shaftLight, 1.0) * smoothstep(0.012, 0.15, shaftLight);
        }
    }
    glare = vec4(highlights * 0.25, shafts * 0.25);
}
