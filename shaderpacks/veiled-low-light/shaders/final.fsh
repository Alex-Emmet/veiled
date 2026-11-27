#version 330 compatibility
#include "/lib/color.glsl"

uniform sampler2D colortex0;
uniform sampler2D colortex6;
uniform sampler2D depthtex0;
uniform mat4 gbufferProjectionInverse;
uniform float frameTimeCounter;
uniform float blindness;
uniform float darknessFactor;
in vec2 uv;

layout(location = 0) out vec4 fragColor;

float grain(vec2 pixel, float time) {
    vec3 p = fract(vec3(pixel, time) * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

void main() {
    vec3 response = texture(colortex6, uv).rgb;
    if (blindness > 0.0 || darknessFactor > 0.0) {
        float depth = texture(depthtex0, uv).r;
        vec4 view = gbufferProjectionInverse * vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
        float distanceToCamera = length(view.xyz) / max(abs(view.w), 1e-6);
        response *= 1.0 - max(blindness * smoothstep(1.0, 5.0, distanceToCamera),
            darknessFactor * smoothstep(2.0, 15.0, distanceToCamera));
    }

    vec3 display = toSrgb(response / (1.0 + max(max(response.r, response.g), response.b)));
    float tick = frameTimeCounter * 28.0;
    vec2 pixel = floor(gl_FragCoord.xy);
    float noise = mix(grain(pixel, floor(tick)), grain(pixel, floor(tick) + 1.0), fract(tick));
    float sceneLight = luminance(texture(colortex0, uv).rgb);
    float amplitude = 0.013 * (1.0 - smoothstep(0.00015, 0.013, sceneLight));
    fragColor = vec4(clamp(display + (noise - 0.5) * amplitude, 0.0, 1.0), 1.0);
}
