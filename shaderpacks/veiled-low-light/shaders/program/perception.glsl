#include "/lib/color.glsl"
#include "/lib/pipeline/generated_runtime_parameters.glsl"
#include "/lib/atmosphere.glsl"

#if defined(LIGHT_GLARE) && !defined(VEILED_FILTERED_BLOOM_ACTIVE)
const bool colortex5MipmapEnabled = true;
#endif

#ifdef VEILED_PERSISTENCE_ACTIVE
/* RENDERTARGETS: 0,6 */
layout(location = 1) out vec4 persistenceHistory;
#else
/* RENDERTARGETS: 0 */
#endif
layout(location = 0) out vec4 perception;

uniform sampler2D colortex0;
#if defined(DARK_ADAPTATION) || defined(VEILED_PERSISTENCE_ACTIVE)
uniform sampler2D colortex4;
#endif
#ifdef VEILED_FILTERED_BLOOM_ACTIVE
uniform sampler2D colortex18;
#elif defined(LIGHT_GLARE)
uniform sampler2D colortex5;
#endif
#ifdef VEILED_PERSISTENCE_ACTIVE
uniform sampler2D colortex6;
#endif
#include "/lib/pipeline/depth.glsl"
#include "/lib/pipeline/hand_depth.glsl"

#ifdef VEILED_PERSISTENCE_ACTIVE
uniform mat4 gbufferPreviousProjection;
uniform mat4 gbufferModelView;
uniform mat4 gbufferPreviousModelView;
uniform vec4 veiledCameraDelta;
#include "/lib/lighting/contact_metadata.glsl"
#include "/lib/temporal/actor.glsl"
uniform float frameTime;
#endif
uniform float nightVision;
in vec2 uv;

const vec2 detailOffsets[8] = vec2[8](
    vec2(1, 0), vec2(-1, 0), vec2(0, 1), vec2(0, -1),
    vec2(1, 1), vec2(-1, 1), vec2(1, -1), vec2(-1, -1)
);

float logDepth(vec2 coord) {
    ivec2 pixel = ivec2(coord * vec2(textureSize(depthtex0, 0)));
    vec4 hand = handDepthGuide(pixel);
    if (isHandDepth(hand)) return -log2(1.0 + max(abs(hand.z), 1.0e-6));

    float clipDepth = texelFetch(depthtex0, pixel, 0).r * 2.0 - 1.0;
    // The view-space depth of a perspective projection depends only on clip-space Z and W.
    vec2 viewZW = gbufferProjectionInverse[2].zw * clipDepth + gbufferProjectionInverse[3].zw;
    return log2(1.0 + abs(viewZW.x) / max(abs(viewZW.y), 1e-6));
}

vec3 suppressDetail(vec3 center, float light, float depth, float rods) {
    vec2 pixel = 1.0 / vec2(textureSize(colortex0, 0));
    vec2 radius = pixel * mix(1.0, max(2.2, 3.5 / (1080.0 * pixel.y)), rods);
    vec3 sum = center * 2.0;
    float weights = 2.0;
    for (int i = 0; i < 8; ++i) {
        vec2 coord = clamp(uv + detailOffsets[i] * radius, pixel * 0.5, 1.0 - pixel * 0.5);
        vec3 neighbor = textureLod(colortex0, coord, 0.0).rgb;
        float relativeEdge = abs(luminance(neighbor) - light) / max(light, 0.0008);
        float contrastWeight = 1.0 - smoothstep(0.55, 1.5, relativeEdge);
        if (contrastWeight <= 0.0) continue;

        float depthWeight = 1.0 - smoothstep(0.015, 0.09, abs(logDepth(coord) - depth));
        float weight = depthWeight * contrastWeight;
        sum += neighbor * weight;
        weights += weight;
    }
    return mix(center, sum / weights, rods * 0.88);
}

float adaptationGain(float light, float gain) {
    // Return to unit gain and slope at the highlight knee without reversing the brightness ramp.
    const float knee = 0.18;
    float x = clamp(light / knee, 0.0, 1.0);
    float lift = gain - 1.0;
    return 1.0 + lift * (1.0 - x) * (1.0 - x) / (1.0 + lift * x);
}

void main() {
    vec3 scene = max(textureLod(colortex0, uv, 0.0).rgb, vec3(0.0));
    float light = luminance(scene);
#if (VEILED_RENDER_DEBUG > 0 && VEILED_RENDER_DEBUG < 13) || VEILED_RENDER_DEBUG >= 21
    perception = vec4(scene, light);
#ifdef VEILED_PERSISTENCE_ACTIVE
    persistenceHistory = vec4(0.0);
#endif
    return;
#endif

    float rods = (1.0 - smoothstep(0.003, 0.10, light)) * (1.0 - nightVision);
#if defined(LOW_LIGHT_SOFTENING) || defined(VEILED_PERSISTENCE_ACTIVE)
    float depth = logDepth(uv);
#else
    float depth = 0.0;
#endif

#ifdef LOW_LIGHT_SOFTENING
    if (rods > 0.01 && light > 0.0) {
        scene = suppressDetail(scene, light, depth, rods);
    }
#endif

    float filteredLight = luminance(scene);
    vec3 response = scene;
#ifdef LOW_LIGHT_DESATURATION
    response = mix(scene, vec3(filteredLight), rods);
#endif

#ifdef DARK_ADAPTATION
    float adaptation = texelFetch(colortex4, ivec2(0), 0).r;
    float maxGain = 5.0;
#ifdef PERIPHERAL_SENSITIVITY
    // A crosshair-centered approximation of off-foveal sensitivity.
    vec2 extent = vec2(textureSize(colortex0, 0));
    vec2 screen = (uv - taaCurrentJitterUv() - 0.5) * vec2(extent.x / extent.y, 1.0);
    float peripheral = smoothstep(0.03, 0.23, length(screen));
    maxGain += peripheral * 0.85;
#endif
    float rodLight = dot(scene, vec3(0.055, 0.775, 0.170));
    float gain = mix(mix(0.24, maxGain, adaptation), 1.0, nightVision);
    float detection = smoothstep(0.000025, mix(0.0045, 0.00026, adaptation), rodLight);
    float visibility = mix(1.0, detection, rods);
    response = response * adaptationGain(filteredLight, gain) * visibility;
#endif
    response *= mix(1.0, 3.5, nightVision);

#ifdef VEILED_PERSISTENCE_ACTIVE
    float persistenceSignal = clamp(luminance(response), 0.0, 0.08);
#endif

#ifdef VEILED_FILTERED_BLOOM_ACTIVE
    vec4 glare = textureLod(colortex18, uv, 0.0);
    vec3 bloom = max(glare.rgb, vec3(0.0))
        + vec3(0.87, 0.94, 1.0) * max(glare.a, 0.0) * 0.32;
    response += bloom * veiledBloomStrengthValue();
#elif defined(LIGHT_GLARE)
    float daylightExposure = daylight() * smoothstep(0.12, 0.80, cameraSkylight());
    vec4 nearGlow = textureLod(colortex5, uv, 1.4);
    vec4 softGlow = textureLod(colortex5, uv, 3.0);
    vec4 wideGlow = textureLod(colortex5, uv, 5.2);
    vec3 bloom = nearGlow.rgb * 0.18 + softGlow.rgb * 0.14 + wideGlow.rgb * 0.07;
    vec3 daylightBloom = max(nearGlow.rgb - wideGlow.rgb * 0.80, vec3(0.0)) * 0.18
        + max(softGlow.rgb - wideGlow.rgb * 0.80, vec3(0.0)) * 0.14 + wideGlow.rgb * 0.025;
    bloom = mix(bloom, daylightBloom, daylightExposure);
    float shaftGlow = nearGlow.a * 0.17 + softGlow.a * 0.28 + wideGlow.a * 0.15;
    float localShaftGlow = max(nearGlow.a - wideGlow.a, 0.0) * 0.34
        + max(softGlow.a - wideGlow.a, 0.0) * 0.25;
    bloom += vec3(0.87, 0.94, 1.0) * mix(shaftGlow, localShaftGlow, daylightExposure);
    response = response / (1.0 + 1.55 * luminance(bloom)) + bloom;
#endif

#ifdef VEILED_PERSISTENCE_ACTIVE
    float cameraMotion = length(veiledCameraDelta.xyz)
        + length(gbufferModelView[2].xyz - gbufferPreviousModelView[2].xyz)
        + length(gbufferModelView[1].xyz - gbufferPreviousModelView[1].xyz);
    bool historyValid = texelFetch(colortex4, ivec2(0, 0), 0).g > 0.5;
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 owner = handDepthGuide(pixel);
    float rawDepth = texelFetch(depthtex0, pixel, 0).r;
    bool depthMatches = rawDepth < 1.0
        && abs(owner.z - rawDepth) <= surfaceDepthIdentityTolerance;
    bool staticSurface = owner.w == staticSurfacePolicy && depthMatches;
    bool projectionStable =
        all(equal(gbufferProjection[0], gbufferPreviousProjection[0]))
        && all(equal(gbufferProjection[1], gbufferPreviousProjection[1]))
        && all(equal(gbufferProjection[2], gbufferPreviousProjection[2]))
        && all(equal(gbufferProjection[3], gbufferPreviousProjection[3]));

    vec4 jitter = texelFetch(colortex4, ivec2(2, 0), 0);
    vec2 previousUv = uv + jitter.zw - jitter.xy;
    float previousDepth = depth;
    vec3 previousNormal = vec3(0.0);
    bool supported = staticSurface;
    bool projected = staticSurface && veiledCameraDelta.w == 1.0 && cameraMotion < 0.001 && projectionStable;
    float normalCode = 0.0;
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
    bool actor = actorTemporalPolicy(owner.w) && depthMatches;
    if (actor) {
        supported = true;
        normalCode = packActorNormal(decodeOctNormal(owner.xy));
        float linearDepth;
        projected = reprojectActor(pixel, jitter.zw, previousUv, linearDepth, previousNormal);
        if (projected) previousDepth = log2(1.0 + linearDepth);
    }
#endif
    float retained = supported ? persistenceSignal : 0.0;
    if (historyValid && projected && all(greaterThanEqual(previousUv, vec2(0.0)))
            && all(lessThan(previousUv, vec2(1.0)))) {
        ivec2 previousPixel = ivec2(previousUv * vec2(textureSize(colortex6, 0)));
        vec4 previous = texelFetch(colortex6, previousPixel, 0);
        float agreement = 1.0 - smoothstep(0.003, 0.015, abs(previous.y - previousDepth));
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
        if (previous.z != owner.w || (actor && (previous.w < 1.0
                || dot(unpackActorNormal(previous.w), previousNormal) < 0.92))) agreement = 0.0;
#endif
        float decayed = previous.x * agreement * exp(-max(frameTime, 0.0) / 0.085);
        retained = max(retained, decayed);
        response += vec3(max(0.0, retained - persistenceSignal) * rods * 0.065);
    }
    persistenceHistory = vec4(retained >= 0.00001 ? retained : 0.0,
        supported ? depth : 0.0, supported ? owner.w : 0.0, normalCode);
#endif

    perception = vec4(max(response, vec3(0.0)), light);
}
