#include "/lib/temporal/validation.glsl"
#include "/lib/temporal/reprojection.glsl"
#include "/lib/temporal/clip.glsl"

/* RENDERTARGETS: 0,2,3 */
layout(location = 0) out vec4 sceneOut;
layout(location = 1) out vec4 historyOut;
layout(location = 2) out vec4 guideOut;

uniform sampler2D colortex0;
uniform sampler2D colortex2;
uniform sampler2D colortex3;
uniform sampler2D colortex9;
uniform sampler2D colortex11;
uniform vec4 veiledTaaLocalLightMin;
uniform vec4 veiledTaaLocalLightMax;

bool insideImage(ivec2 pixel, ivec2 extent) {
    return all(greaterThanEqual(pixel, ivec2(0))) && all(lessThan(pixel, extent));
}

bool lightingChangedAt(vec3 viewPosition) {
    if (veiledTaaLocalLightMin.w < 0.5) return false;

    vec3 position = (gbufferModelViewInverse * vec4(viewPosition, 1.0)).xyz;
    return all(greaterThanEqual(position, veiledTaaLocalLightMin.xyz))
        && all(lessThanEqual(position, veiledTaaLocalLightMax.xyz));
}

bool loadStaticGuide(ivec2 pixel, ivec2 extent, out vec3 position, out vec3 normal, out float policy) {
    vec4 guide = texelFetch(colortex9, pixel, 0);
    float depth = texelFetch(depthtex0, pixel, 0).r;
    if (guide.w < staticSurfacePolicy || !finiteVector(guide) || !(depth >= 0.0 && depth < 1.0)
            || abs(guide.z - depth) > surfaceDepthIdentityTolerance) return false;

    position = viewPointAtDepth((vec2(pixel) + 0.5) / vec2(extent), depth);
    if (!finiteVector(vec4(position, 0.0)) || -position.z <= 0.0) return false;

    normal = decodeOctNormal(guide.xy);
    policy = guide.w;
    return true;
}

bool gatherHistory(vec2 previousUv, float previousDepth, vec3 normal, float policy,
        ivec2 extent, out vec4 history) {
    vec2 footprint = previousUv * vec2(extent) - 0.5;
    ivec2 first = ivec2(floor(footprint));
    vec2 fraction = fract(footprint);
    const float normalAgreement = 0.92;
    float depthTolerance = max(0.04, 0.005 * previousDepth);
    float total = 0.0;
    history = vec4(0.0);

    for (int y = 0; y < 2; ++y) {
        for (int x = 0; x < 2; ++x) {
            ivec2 pixel = first + ivec2(x, y);
            vec2 weights = mix(1.0 - fraction, fraction, vec2(x, y));
            float weight = weights.x * weights.y;
            if (weight <= 0.0 || !insideImage(pixel, extent)) continue;

            vec4 guide = texelFetch(colortex3, pixel, 0);
            if (guide.w != policy || !finiteVector(guide)
                    || abs(guide.z - previousDepth) > depthTolerance
                    || dot(decodeOctNormal(guide.xy), normal) < normalAgreement) continue;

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
            if (!loadStaticGuide(neighbor, extent, point, direction, neighborPolicy)
                    || neighborPolicy != policy
                    || lightingChangedAt(point)
                    || abs(dot(normal, mat3(gbufferModelViewInverse) * (point - position))) > 0.05
                    || dot(direction, normal) < 0.92) continue;

            vec4 tap = texelFetch(colortex0, neighbor, 0);
            if (!finiteVector(tap)) continue;
            low = min(low, tap.rgb);
            high = max(high, tap.rgb);
        }
    }
    return clipHistory(history, low, high);
}

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 extent = textureSize(colortex0, 0);
    vec4 current = texelFetch(colortex0, pixel, 0);
    float reactive = clamp(texelFetch(colortex11, pixel, 0).r, 0.0, 1.0);

    sceneOut = current;
    historyOut = vec4(current.rgb, 1.0);
    guideOut = vec4(0.0);
#ifdef VEILED_SURFACE_DEBUG
    return;
#endif

    vec3 position;
    vec3 normal;
    float policy;
    bool canSeed = taaActiveView() && finiteVector(current) && reactive <= 0.05
        && loadStaticGuide(pixel, extent, position, normal, policy);
    if (canSeed && (lightingChangedAt(position)
            || (policy > staticSurfacePolicy && veiledTaaLocalLightMin.w >= 0.5))) {
        reactive = 1.0;
        canSeed = false;
    }
    if (canSeed) {
        guideOut = vec4(encodeOctNormal(normal), -position.z, policy);
    }

    vec2 jitter;
    vec2 previousUv;
    float previousDepth;
    vec4 history;
    bool descriptorValid = taaPreviousDescriptor(extent, jitter);
    bool projected = canSeed && descriptorValid && reprojectStaticSurface(position, jitter, previousUv, previousDepth);
    bool reuse = projected && gatherHistory(previousUv, previousDepth, normal, policy, extent, history);
    if (reuse) {
        vec3 clipped = clipToNeighborhood(pixel, extent, position, normal, policy, current.rgb, history.rgb);
        float disagreement = length(history.rgb - current.rgb) / max(max(length(current.rgb), length(history.rgb)), 0.002);
        float agreement = 1.0 - smoothstep(0.12, 0.65, disagreement);
        float age = min(1.0 + history.a * (1.0 - reactive) * agreement, 12.0);
        sceneOut.rgb = mix(current.rgb, clipped, 1.0 - 1.0 / age);
        historyOut = vec4(sceneOut.rgb, age);
    }

#if VEILED_RENDER_DEBUG == 7
    sceneOut.rgb = vec3(reactive);
#elif VEILED_RENDER_DEBUG == 8
    sceneOut.rgb = vec3(float(canSeed), float(projected), float(reuse));
#elif VEILED_RENDER_DEBUG == 9
    sceneOut.rgb = vec3(historyOut.a / 12.0);
#endif
}
