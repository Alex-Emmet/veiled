#version 330 compatibility
#include "/lib/color.glsl"

const bool colortex0MipmapEnabled = true;
/* RENDERTARGETS: 4 */
layout(location = 0) out vec4 eye;

uniform sampler2D colortex0;
uniform sampler2D colortex4;
uniform float frameTime;
uniform int frameCounter;

void main() {
    vec2 extent = vec2(textureSize(colortex0, 0));
    float mip = max(log2(min(extent.x, extent.y) / 12.0), 0.0);
    float average = 0.0;
    float peak = 0.0;
    float totalWeight = 0.0;
    for (int y = -2; y <= 2; ++y) {
        for (int x = -2; x <= 2; ++x) {
            vec2 offset = vec2(x, y) * 0.17;
            float weight = 1.0 - length(offset);
            float light = luminance(textureLod(colortex0, 0.5 + offset, mip).rgb);
            average += weight * log2(1.0 + 64.0 * light);
            totalWeight += weight;
            peak = max(peak, light * weight);
        }
    }
    float mean = (exp2(average / totalWeight) - 1.0) / 64.0;
    float target = 1.0 - smoothstep(0.003, 0.28, max(mean, 0.38 * peak));
    vec4 previous = texelFetch(colortex4, ivec2(0), 0);
    float sensitivity = frameCounter <= 1 || previous.a < 0.5 ? target : previous.r;
    float seconds = target > sensitivity ? 12.0 : 0.35;
    sensitivity = mix(sensitivity, target, 1.0 - exp(-min(frameTime, 0.25) / seconds));
    eye = vec4(sensitivity, 0.0, 0.0, 1.0);
}
