#version 330 compatibility
#include "/lib/color.glsl"

// Iris reads the symbolic format names, and GLSL needs their OpenGL values.
const int RGBA16F = 0x881A;
const int RGBA32F = 0x8814;
const int colortex0Format = RGBA16F;
const int colortex4Format = RGBA32F;
const int colortex5Format = RGBA16F;
const int colortex6Format = RGBA16F;
const bool colortex4Clear = false;
const bool colortex6Clear = false;

/* RENDERTARGETS: 5 */
layout(location = 0) out vec4 glare;

uniform sampler2D colortex0;
in vec2 uv;

void main() {
    vec2 pixel = 1.0 / vec2(textureSize(colortex0, 0));
    float highlight = 0.0;
    for (int y = -1; y <= 1; y += 2) {
        for (int x = -1; x <= 1; x += 2) {
            float light = luminance(texture(colortex0, uv + vec2(x, y) * pixel).rgb);
            highlight += max(light - 0.42, 0.0);
        }
    }
    glare = vec4(vec3(highlight * 0.25), 1.0);
}
