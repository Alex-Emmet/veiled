#version 330 compatibility
#include "/lib/color.glsl"

const bool colortex5MipmapEnabled = true;
/* RENDERTARGETS: 6 */
layout(location = 0) out vec4 perception;

uniform sampler2D colortex0;
uniform sampler2D colortex4;
uniform sampler2D colortex5;
uniform sampler2D colortex6;
uniform sampler2D depthtex0;
uniform mat4 gbufferProjectionInverse;
uniform mat4 gbufferProjection;
uniform mat4 gbufferPreviousProjection;
uniform mat4 gbufferModelView;
uniform mat4 gbufferPreviousModelView;
uniform vec3 cameraPosition;
uniform vec3 previousCameraPosition;
uniform float frameTime;
uniform int frameCounter;
uniform float nightVision;
in vec2 uv;

const vec2 detailOffsets[8] = vec2[8](
    vec2(1, 0), vec2(-1, 0), vec2(0, 1), vec2(0, -1),
    vec2(1, 1), vec2(-1, 1), vec2(1, -1), vec2(-1, -1)
);

float logDepth(vec2 coord) {
    float depth = texture(depthtex0, coord).r;
    vec4 view = gbufferProjectionInverse * vec4(coord * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    return log2(1.0 + abs(view.z) / max(abs(view.w), 1e-6));
}

vec3 suppressDetail(vec3 center, float light, float depth, float rods) {
    vec2 pixel = 1.0 / vec2(textureSize(colortex0, 0));
    vec2 radius = pixel * mix(1.0, max(2.0, 3.2 / (1080.0 * pixel.y)), rods);
    vec3 sum = center * 2.0;
    float weights = 2.0;
    for (int i = 0; i < 8; ++i) {
        vec2 coord = clamp(uv + detailOffsets[i] * radius, pixel * 0.5, 1.0 - pixel * 0.5);
        vec3 neighbor = texture(colortex0, coord).rgb;
        float depthWeight = 1.0 - smoothstep(0.015, 0.09, abs(logDepth(coord) - depth));
        float relativeEdge = abs(luminance(neighbor) - light) / max(light, 0.0008);
        float contrastWeight = 1.0 - smoothstep(0.55, 1.5, relativeEdge);
        float weight = depthWeight * contrastWeight;
        sum += neighbor * weight;
        weights += weight;
    }
    return mix(center, sum / weights, rods * 0.88);
}

void main() {
    vec3 scene = max(texture(colortex0, uv).rgb, vec3(0.0));
    float light = luminance(scene);
    float depth = logDepth(uv);
    float adaptation = texelFetch(colortex4, ivec2(0), 0).r;
    float rods = (1.0 - smoothstep(0.003, 0.10, light)) * (1.0 - nightVision);

    if (rods > 0.01 && light > 0.0) {
        scene = suppressDetail(scene, light, depth, rods);
    }

    // A crosshair-centered approximation of off-foveal sensitivity.
    vec2 extent = vec2(textureSize(colortex0, 0));
    vec2 screen = (uv - 0.5) * vec2(extent.x / extent.y, 1.0);
    float peripheral = smoothstep(0.03, 0.23, length(screen));
    float rodLight = dot(scene, vec3(0.055, 0.775, 0.170));
    float rodGain = mix(0.24, 5.0 + peripheral * 0.85, adaptation);
    float detection = smoothstep(0.000025, mix(0.0045, 0.00026, adaptation), rodLight);
    vec3 response = mix(scene * mix(1.0, 3.5, nightVision), vec3(rodLight * rodGain * detection), rods);

    float glare = textureLod(colortex5, uv, 1.5).r * 0.085
        + textureLod(colortex5, uv, 3.5).r * 0.060
        + textureLod(colortex5, uv, 5.5).r * 0.040;
    response = response / (1.0 + 4.0 * glare) + vec3(glare);

    // Skip persistence when the previous pixel can belong to another surface.
    float cameraMotion = length(cameraPosition - previousCameraPosition)
        + length(gbufferModelView[2].xyz - gbufferPreviousModelView[2].xyz)
        + length(gbufferModelView[1].xyz - gbufferPreviousModelView[1].xyz)
        + abs(gbufferProjection[1][1] - gbufferPreviousProjection[1][1]);
    if (frameCounter > 1 && rods > 0.01 && cameraMotion < 0.001 && light > 0.0) {
        vec4 previous = texture(colortex6, uv);
        float difference = length(previous.rgb - response) / max(length(response), 0.001);
        float agreement = (1.0 - smoothstep(0.10, 0.55, difference))
            * (1.0 - smoothstep(0.003, 0.015, abs(previous.a - depth)));
        float persistence = rods * agreement * exp(-frameTime / 0.085);
        response = mix(response, previous.rgb, persistence);
    }

    perception = vec4(max(response, vec3(0.0)), depth);
}
