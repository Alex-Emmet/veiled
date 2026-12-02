#include "/lib/lighting/contact_metadata.glsl"
#include "/lib/depthRay.glsl"
#include "/lib/skylight.glsl"

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 scene;

uniform sampler2D colortex0;
uniform sampler2D colortex1;
uniform sampler2D colortex9;
uniform mat4 gbufferModelView;
#include "/lib/atmosphere/environment.glsl"

#ifdef VEILED_PRIMARY_CONTACTS
float receiverFootprint(vec2 uv, vec3 point, vec3 normal) {
    vec2 texel = 1.0 / vec2(textureSize(depthtex2, 0));
    float footprint = 0.0;
    for (int i = 0; i < 2; ++i) {
        vec3 direction = normalize(viewPointAtDepth(uv + (i == 0 ? vec2(texel.x, 0.0) : vec2(0.0, texel.y)), 0.5));
        float facing = dot(normal, direction);
        if (abs(facing) < 0.01) continue;

        float distanceAlongRay = dot(normal, point) / facing;
        if (distanceAlongRay <= 0.0) continue;
        footprint = max(footprint, min(length(direction * distanceAlongRay - point), 0.12));
    }
    return footprint;
}

float contactOcclusion(vec3 origin, vec3 direction, float limit) {
    const float crossingBias = 0.035;
    const float selfDistance = 0.10;
    float startW = (gbufferProjection * vec4(origin, 1.0)).w;
    float endW = (gbufferProjection * vec4(origin + direction * limit, 1.0)).w;
    if (startW <= 0.01) return 0.0;
    if (endW <= 0.01) {
        limit *= (startW - 0.01) / (startW - endW);
        endW = 0.01;
    }

    vec2 start = projectRayPoint(origin);
    vec2 stop = projectRayPoint(origin + direction * limit);
    vec2 delta = stop - start;
    vec2 endFraction = mix(-start, 1.0 - start, greaterThan(delta, vec2(0.0)))
        / mix(delta, vec2(1.0), lessThan(abs(delta), vec2(1e-6)));
    if (abs(delta.x) < 1e-6) endFraction.x = 1.0;
    if (abs(delta.y) < 1e-6) endFraction.y = 1.0;
    float endT = clamp(min(endFraction.x, endFraction.y), 0.0, 1.0);
    vec2 screenTravel = abs(delta * endT * vec2(textureSize(depthtex2, 0)));
    int steps = int(clamp(ceil(max(screenTravel.x, screenTravel.y) * 0.5), 1.0, 32.0));

    bool previousKnown = false;
    float previousGap = 0.0;
    float previousT = 0.0;
    for (int i = 0; i <= steps; ++i) {
        float t = endT * float(i) / float(steps);
        float travel = projectedRayDistance(t, limit, startW, endW);
        vec2 coord = start + t * delta;
        bool known;
        float gap = rayDepthGap(origin + direction * travel, coord, known);
        if (previousKnown && known && previousGap <= crossingBias && gap > crossingBias && travel > selfDistance) {
            float low = previousT;
            float high = t;
            bool crossingKnown = true;
            for (int iteration = 0; iteration < 5; ++iteration) {
                float mid = 0.5 * (low + high);
                vec3 probe = origin + direction * projectedRayDistance(mid, limit, startW, endW);
                float separation = rayDepthGap(probe, start + mid * delta, crossingKnown);
                if (!crossingKnown) break;
                if (separation > crossingBias) high = mid;
                else low = mid;
            }

            float hit = projectedRayDistance(high, limit, startW, endW);
            vec2 hitUv = start + high * delta;
            float thicknessGap = rayDepthGap(origin + direction * hit, hitUv, crossingKnown);
            if (crossingKnown && hit > selfDistance && hit < limit - 0.05
                    && thicknessGap > crossingBias && thicknessGap < 0.28) {
                vec2 edge = min(hitUv, 1.0 - hitUv);
                return smoothstep(0.0, 0.035, min(edge.x, edge.y))
                    * smoothstep(selfDistance, 0.25, hit) * (1.0 - smoothstep(4.0, 11.5, hit));
            }
        }
        previousKnown = known;
        previousGap = gap;
        previousT = t;
    }
    return 0.0;
}
#endif

#ifdef VEILED_ACTOR_AMBIENT_OCCLUSION_ACTIVE
float actorAmbientOcclusion(vec3 point, vec3 normal, ivec2 extent) {
    const float radius = 0.30;
    float occlusion = 0.0;
    for (int i = 0; i < 8; ++i) {
        float angle = float(i) * 0.78539816;
        float sampleRadius = (i & 1) == 0 ? 0.45 * radius : 0.8 * radius;
        vec2 uv = projectRayPoint(point + sampleRadius * vec3(cos(angle), sin(angle), 0.0));
        if (any(lessThan(uv, vec2(0.0))) || any(greaterThanEqual(uv, vec2(1.0)))) continue;
        ivec2 pixel = ivec2(uv * vec2(extent));
        if (texelFetch(colortex1, pixel, 0).a != celestialContactContribution) continue;
        vec4 guide = texelFetch(colortex9, pixel, 0);
        float depth = texelFetch(depthtex2, pixel, 0).r;
        if (depth >= 1.0 || abs(depth - guide.z) > surfaceDepthIdentityTolerance) continue;
        if (abs(texelFetch(depthtex0, pixel, 0).r - depth) > surfaceDepthIdentityTolerance) continue;

        vec3 samplePoint = viewPointAtDepth((vec2(pixel) + 0.5) / vec2(extent), depth);
        vec3 delta = samplePoint - point;
        float distanceToSurface = length(delta);
        if (distanceToSurface <= 0.02 || distanceToSurface >= radius) continue;
        vec3 direction = delta / distanceToSurface;
        vec3 sampleNormal = mat3(gbufferModelView) * decodeOctNormal(guide.xy);
        if (dot(sampleNormal, -direction) <= 0.0) continue;
        occlusion += max(dot(normal, direction), 0.0) * (1.0 - distanceToSurface / radius);
    }
    return occlusion / 8.0;
}
#endif

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    scene = texelFetch(colortex0, pixel, 0);
#if defined(VEILED_SURFACE_DEBUG)
    return;
#endif
    if (isEyeInWater != 0) return;

    vec4 metadata = texelFetch(colortex9, pixel, 0);
    vec4 contribution = texelFetch(colortex1, pixel, 0);
    if (contribution.a == 0.0 || all(lessThanEqual(contribution.rgb, vec3(0.0)))) return;

    float opaque = texelFetch(depthtex2, pixel, 0).r;
    float front = texelFetch(depthtex0, pixel, 0).r;
    if (opaque >= 1.0 || abs(metadata.z - opaque) > surfaceDepthIdentityTolerance
            || abs(front - opaque) > surfaceDepthIdentityTolerance) return;

    ivec2 extent = textureSize(depthtex2, 0);
    vec2 uv = (vec2(pixel) + 0.5) / vec2(extent);
    vec3 point = viewPointAtDepth(uv, opaque);
    vec3 normal = normalize(mat3(gbufferModelView) * decodeOctNormal(metadata.xy));

#ifdef VEILED_PRIMARY_CONTACTS
    if (metadata.w >= staticSurfacePolicy && contribution.a == celestialContactContribution) {
        vec3 rayOrigin = point + normal * receiverFootprint(uv, point, normal) * CONTACT_NORMAL_OFFSET_PIXELS;
        bool lunar;
        vec3 direction = skyLightDirection(lunar);
        scene.rgb = max(scene.rgb - contribution.rgb * contactOcclusion(rayOrigin, direction, 11.5), vec3(0.0));
    }
#endif
#if defined(VEILED_ACTOR_AMBIENT_OCCLUSION_ACTIVE) && !defined(VEILED_LIGHTING_DEBUG)
    if (contribution.a == actorAmbientContribution) {
        scene.rgb = max(scene.rgb - contribution.rgb * actorAmbientOcclusion(point, normal, extent), vec3(0.0));
    }
#endif
}
