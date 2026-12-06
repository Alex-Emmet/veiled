#include "/lib/temporal/validation.glsl"
#include "/lib/temporal/reprojection.glsl"
#include "/lib/temporal/clip.glsl"
#include "/lib/temporal/hand.glsl"
#include "/lib/temporal/actor.glsl"
#include "/lib/atmosphere/environment.glsl"
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
#include "/lib/reflection/history.glsl"
#endif

/* RENDERTARGETS: 0,2,3 */
layout(location = 0) out vec4 sceneOut;
layout(location = 1) out vec4 historyOut;
layout(location = 2) out vec4 guideOut;

uniform sampler2D colortex0;
uniform sampler2D colortex2;
uniform sampler2D colortex3;
uniform sampler2D colortex9;
uniform sampler2D colortex11;
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
uniform bool veiledReflectionTargetsReady;
uniform sampler2D colortex25;
#endif
uniform vec4 veiledTaaLocalLightMin;
uniform vec4 veiledTaaLocalLightMax;
uniform bool veiledHandMotionValid;
uniform mat4 veiledHandPreviousView;
uniform mat4 veiledHandPreviousProjection;
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
uniform mat4 gbufferModelView;
#endif

const float skyPolicy = -1.0;

vec3 carriedReflection(ivec2 pixel) {
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
    if (veiledReflectionTargetsReady) return max(texelFetch(colortex25, pixel, 0).rgb, vec3(0.0));
#endif
    return vec3(0.0);
}

bool insideImage(ivec2 pixel, ivec2 extent) {
    return all(greaterThanEqual(pixel, ivec2(0))) && all(lessThan(pixel, extent));
}

bool lightingChangedAt(vec3 viewPosition) {
    if (veiledTaaLocalLightMin.w < 0.5) return false;

    vec3 position = (gbufferModelViewInverse * vec4(viewPosition, 1.0)).xyz;
    return all(greaterThanEqual(position, veiledTaaLocalLightMin.xyz))
        && all(lessThanEqual(position, veiledTaaLocalLightMax.xyz));
}

bool loadSurfaceGuide(ivec2 pixel, ivec2 extent, out vec3 position, out vec3 normal, out float policy) {
    vec4 guide = texelFetch(colortex9, pixel, 0);
    float depth = texelFetch(depthtex0, pixel, 0).r;
    if (!finiteVector(guide)) return false;

    if (guide.w <= handPolicy) {
        position = guide.xyz;
        normal = decodeHandNormal(guide.w);
        policy = handPolicy;
        return -position.z > 0.0;
    }

    vec2 sampleUv = (vec2(pixel) + 0.5) / vec2(extent);
    if (depth == 1.0 && guide.w == 0.0 && hasSkylight && isEyeInWater == 0) {
        position = viewPointAtDepth(sampleUv, 0.5);
        normal = normalize(mat3(gbufferModelViewInverse) * position);
        policy = skyPolicy;
        return finiteVector(vec4(normal, 0.0));
    }

    if (guide.w < staticSurfacePolicy || !(depth >= 0.0 && depth < 1.0)
            || abs(guide.z - depth) > surfaceDepthIdentityTolerance) return false;

    position = viewPointAtDepth(sampleUv, depth);
    if (!finiteVector(vec4(position, 0.0)) || -position.z <= 0.0) return false;

    normal = decodeOctNormal(guide.xy);
    policy = guide.w;
    return true;
}

bool gatherHistory(vec2 previousUv, float previousDepth, vec2 previousReflection, vec3 normal, float policy,
        ivec2 extent, out vec4 history) {
    vec2 footprint = previousUv * vec2(extent) - 0.5;
    ivec2 first = ivec2(floor(footprint));
    vec2 fraction = fract(footprint);
    const float normalAgreement = 0.92;
    float depthTolerance = max(policy == handPolicy ? 0.003 : 0.04, 0.005 * previousDepth);
    float total = 0.0;
    history = vec4(0.0);

    for (int y = 0; y < 2; ++y) {
        for (int x = 0; x < 2; ++x) {
            ivec2 pixel = first + ivec2(x, y);
            vec2 weights = mix(1.0 - fraction, fraction, vec2(x, y));
            float weight = weights.x * weights.y;
            if (weight <= 0.0 || !insideImage(pixel, extent)) continue;

            vec4 guide = texelFetch(colortex3, pixel, 0);
            if (guide.w != policy || !finiteVector(guide) || abs(guide.z - previousDepth) > depthTolerance) continue;
            if (previousReflection.x > 0.0) {
                if (abs(guide.x - previousReflection.x) > max(0.02, 0.005 * previousReflection.x)
                        || abs(guide.y - previousReflection.y) > 0.002) continue;
            } else if (dot(decodeOctNormal(guide.xy), normal) < normalAgreement) continue;

            vec4 tap = texelFetch(colortex2, pixel, 0);
            if (!finiteVector(tap) || tap.a < 1.0) continue;
            history += tap * weight;
            total += weight;
        }
    }
    if (total <= 0.0) return false;

    history /= total;
    history.a = 1.0 + (history.a - 1.0) * total;
    return true;
}

vec3 clipToNeighborhood(ivec2 pixel, ivec2 extent, vec3 position, vec3 normal, float policy,
        vec3 current, vec3 history) {
    vec3 low = current;
    vec3 high = current;
    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            if (x == 0 && y == 0) continue;

            ivec2 neighbor = pixel + ivec2(x, y);
            if (!insideImage(neighbor, extent) || texelFetch(colortex11, neighbor, 0).r > 0.05) continue;

            vec3 point;
            vec3 direction;
            float neighborPolicy;
            if (!loadSurfaceGuide(neighbor, extent, point, direction, neighborPolicy)
                    || neighborPolicy != policy
                    || dot(direction, normal) < 0.92) continue;
            if (policy == handPolicy && abs(dot(normal, point - position)) > 0.01) continue;
            if (policy >= staticSurfacePolicy && (lightingChangedAt(point)
                    || abs(dot(normal, mat3(gbufferModelViewInverse) * (point - position))) > 0.05)) continue;

            vec4 tap = texelFetch(colortex0, neighbor, 0);
            if (!finiteVector(tap)) continue;
            vec3 base = max(tap.rgb - carriedReflection(neighbor), vec3(0.0));
            low = min(low, base);
            high = max(high, base);
        }
    }
    return clipHistory(history, low, high);
}

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 extent = textureSize(colortex0, 0);
    vec4 current = texelFetch(colortex0, pixel, 0);
    vec3 reflectionNow = carriedReflection(pixel);
    vec3 base = max(current.rgb - reflectionNow, vec3(0.0));
    float reactive = clamp(texelFetch(colortex11, pixel, 0).r, 0.0, 1.0);

    sceneOut = current;
    historyOut = vec4(base, 1.0);
    guideOut = vec4(0.0);
#if defined(VEILED_SURFACE_DEBUG) || VEILED_RENDER_DEBUG == 34
    return;
#endif

    vec3 position;
    vec3 normal = vec3(0.0);
    float policy;
    bool canSeed = taaActiveView() && finiteVector(current) && reactive <= 0.05
        && loadSurfaceGuide(pixel, extent, position, normal, policy);
    bool sky = canSeed && policy == skyPolicy;
    bool hand = canSeed && policy == handPolicy;
    bool reflection = canSeed && policy > staticSurfacePolicy && !actorTemporalPolicy(policy);
    if (canSeed && !sky && !hand && (lightingChangedAt(position)
            || (reflection && veiledTaaLocalLightMin.w >= 0.5))) {
        reactive = 1.0;
        canSeed = false;
    }
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
    vec4 reflectedPath;
    float virtualDepth = 0.0;
    if (canSeed && reflection) {
        reflectedPath = texelFetch(colortex24, pixel, 0);
        virtualDepth = -(gbufferModelView * vec4(reflectedPath.xyz, 1.0)).z;
        canSeed = finiteVector(reflectedPath) && virtualDepth > -position.z;
    }
#endif
    if (canSeed) {
        guideOut = vec4(encodeOctNormal(normal), sky ? 0.0 : -position.z, policy);
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
        if (reflection) guideOut.xy = vec2(virtualDepth, reflectedPath.w);
#endif
    }

    vec2 jitter;
    vec2 previousUv;
    float previousDepth = 0.0;
    vec2 previousReflection = vec2(0.0);
    vec4 history;
    bool descriptorValid = taaPreviousDescriptor(extent, jitter);
    bool projected = false;
    vec3 previousNormal = normal;
    if (canSeed && descriptorValid) {
        if (sky) {
            projected = reprojectSky(normal, jitter, previousUv);
        } else if (hand) {
            if (veiledHandMotionValid) {
                vec4 previousView = veiledHandPreviousView * vec4(position, 1.0);
                previousDepth = -previousView.z;
                previousNormal = normalize(mat3(veiledHandPreviousView) * normal);
                projected = previousDepth > 0.0
                    && historyUv(veiledHandPreviousProjection * previousView, jitter, previousUv);
            }
#ifdef VEILED_TEMPORAL_MOTION_ACTIVE
        } else if (actorTemporalPolicy(policy)) {
            projected = reprojectActor(pixel, jitter, previousUv, previousDepth, previousNormal);
        } else if (reflection) {
            projected = reprojectPlanarReflection(normal, reflectedPath, jitter,
                previousUv, previousDepth, previousReflection.x, previousReflection.y);
#endif
        } else {
            projected = reprojectStaticSurface(position, jitter, previousUv, previousDepth);
        }
    }
    bool reuse = projected && gatherHistory(previousUv, previousDepth, previousReflection, previousNormal,
        policy, extent, history);
    if (reuse) {
        vec3 clipped = clipToNeighborhood(pixel, extent, position, normal, policy, base, history.rgb);
        float disagreement = length(history.rgb - base) / max(max(length(base), length(history.rgb)), 0.002);
        float agreement = 1.0 - smoothstep(0.12, 0.65, disagreement);
        float age = min(1.0 + history.a * (1.0 - reactive) * agreement, 12.0);
        vec3 resolvedBase = mix(base, clipped, 1.0 - 1.0 / age);
        sceneOut.rgb = resolvedBase + reflectionNow;
        historyOut = vec4(resolvedBase, age);
    }

#if VEILED_RENDER_DEBUG == 7
    sceneOut.rgb = vec3(reactive);
#elif VEILED_RENDER_DEBUG == 8
    sceneOut.rgb = vec3(float(canSeed), float(projected), float(reuse));
#elif VEILED_RENDER_DEBUG == 9
    sceneOut.rgb = vec3(historyOut.a / 12.0);
#endif
}
