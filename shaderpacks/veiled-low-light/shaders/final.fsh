#version 330 compatibility
#include "/lib/color.glsl"

#include "/lib/pipeline/features.glsl"

uniform sampler2D colortex0;
#if defined(VEILED_FILTERED_BLOOM_ACTIVE) && VEILED_RENDER_DEBUG >= 13 && VEILED_RENDER_DEBUG <= 20
#if VEILED_RENDER_DEBUG == 14
uniform sampler2D colortex19;
#define BLOOM_DEBUG_BUFFER colortex19
#elif VEILED_RENDER_DEBUG == 15
uniform sampler2D colortex20;
#define BLOOM_DEBUG_BUFFER colortex20
#elif VEILED_RENDER_DEBUG == 16
uniform sampler2D colortex21;
#define BLOOM_DEBUG_BUFFER colortex21
#elif VEILED_RENDER_DEBUG == 17
uniform sampler2D colortex22;
#define BLOOM_DEBUG_BUFFER colortex22
#elif VEILED_RENDER_DEBUG == 18
uniform sampler2D colortex23;
#define BLOOM_DEBUG_BUFFER colortex23
#else
uniform sampler2D colortex18;
#define BLOOM_DEBUG_BUFFER colortex18
#endif
#endif
#include "/lib/pipeline/depth.glsl"
#include "/lib/pipeline/hand_depth.glsl"
uniform float frameTimeCounter;
uniform int veiledPanoramaMoonPhase;
uniform float blindness;
uniform float darknessFactor;
in vec2 uv;

layout(location = 0) out vec4 fragColor;

float grain(vec2 pixel, float time) {
    vec3 p = fract(vec3(pixel, time) * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

vec3 veiledDisplayLinear(vec3 response) {
    response = max(response, vec3(0.0));
    return response / (1.0 + max(max(response.r, response.g), response.b));
}

void main() {
    vec2 texel = 1.0 / vec2(textureSize(colortex0, 0));
    vec2 sceneUv = clamp(uv + taaCurrentJitterUv(), texel * 0.5, 1.0 - texel * 0.5);
#ifdef BLOOM_DEBUG_BUFFER
    vec4 glare = textureLod(BLOOM_DEBUG_BUFFER, sceneUv, 0.0);
    vec3 debugColor = VEILED_RENDER_DEBUG == 19 ? vec3(glare.a) : glare.rgb;
    fragColor = vec4(clamp(debugColor, 0.0, 1.0), 1.0);
    return;
#elif (VEILED_RENDER_DEBUG > 0 && VEILED_RENDER_DEBUG < 13) || VEILED_RENDER_DEBUG >= 21
    fragColor = vec4(clamp(textureLod(colortex0, sceneUv, 0.0).rgb, 0.0, 1.0), 1.0);
    return;
#endif
    vec4 perception = textureLod(colortex0, sceneUv, 0.0);
    vec3 response = perception.rgb;
    if (blindness > 0.0 || darknessFactor > 0.0) {
        ivec2 extent = textureSize(depthtex0, 0);
        ivec2 pixel = clamp(ivec2(sceneUv * vec2(extent)), ivec2(0), extent - 1);
        float depth = texelFetch(depthtex0, pixel, 0).r;
        vec2 depthUv = (vec2(pixel) + 0.5) / vec2(extent);
        vec4 hand = handDepthGuide(pixel);
        float distanceToCamera = isHandDepth(hand) ? length(hand.xyz)
            : length(viewPointAtDepth(depthUv, min(depth, 0.999999)));
        response *= 1.0 - max(blindness * smoothstep(1.0, 5.0, distanceToCamera),
            darknessFactor * smoothstep(2.0, 15.0, distanceToCamera));
    }

    vec3 display = toSrgb(veiledDisplayLinear(response));
#ifdef FILM_GRAIN
    float tick = veiledPanoramaMoonPhase == 0 ? frameTimeCounter * 28.0 : 0.0;
    vec2 pixel = floor(gl_FragCoord.xy);
    float noise = mix(grain(pixel, floor(tick)), grain(pixel, floor(tick) + 1.0), fract(tick));
    float amplitude = 0.013 * (1.0 - smoothstep(0.00015, 0.013, perception.a));
    display += (noise - 0.5) * amplitude;
#endif
    fragColor = vec4(clamp(display, 0.0, 1.0), 1.0);
}
