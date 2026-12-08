#ifndef VEILED_LIGHTING_WIDE_FIELD_GLSL
#define VEILED_LIGHTING_WIDE_FIELD_GLSL

#include "/lib/lpv/wide_publication.glsl"

uniform sampler3D veiledLightingDataTex;

vec4 wideProbeTexel(int level, ivec3 probe, int direction) {
    return texelFetch(veiledLightingDataTex, wideProbeAddress(level, probe, direction), 0);
}

bool wideProbeAvailable(int level, ivec3 probe) {
    return wideProbeTexel(level, probe, 0).a == 1.0
        && all(equal(vec3(probe), vec3(wideProbeTexel(level, probe, 1).a,
            wideProbeTexel(level, probe, 2).a, wideProbeTexel(level, probe, 3).a)));
}

vec4 sampleWideLevel(int level, vec3 receiver, vec3 normal) {
    int scale = wideScales[level];
    ivec3 first = wideFirstProbe(level, cameraPositionInt);
    vec3 position = (vec3(cameraPositionInt - first * scale) + cameraPositionFract + receiver - 0.5) / float(scale);
    ivec3 lower = ivec3(floor(position));
    if (any(lessThan(lower, ivec3(0))) || any(greaterThanEqual(lower + 1, ivec3(wideExtents[level])))) return vec4(0.0);

    vec3 origin = lpvPosition(receiver);
    ivec3 cell = ivec3(floor(origin));
    uint material = opticalMaterial(cell);
    uint geometry = directBakedGeometry(cell, material);
    if (directTraceGeometryFlags(cell, material, geometry, true) != 0u || geometry == directBakedCube
            || (geometry != directBakedMesh && materialFaces(material) == 63u)) return vec4(0.0);

    vec3 sum = vec3(0.0);
    float weights = 0.0;
    int work = int(VEILED_LPV_DIRECT_GEOMETRY_WORK_LIMIT);
    for (int i = 0; i < 8; ++i) {
        ivec3 corner = ivec3(i & 1, (i >> 1) & 1, i >> 2);
        ivec3 probe = first + lower + corner;
        vec3 tap = mix(1.0 - fract(position), fract(position), vec3(corner));
        float weight = tap.x * tap.y * tap.z;
        if (weight <= 0.0 || !wideProbeAvailable(level, probe)) continue;

        vec3 local = vec3(probe * scale - lpvLightWorldOrigin()) + 0.5;
        RayResult path = traceMaterialSegment(origin, local - origin, cell, material, ivec3(floor(local)),
            0u, false, true, work);
        if (path.flags != 0u || any(lessThan(path.transmission, vec3(0.999)))) continue;

        vec3 axisWeight = normal * normal;
        for (int axis = 0; axis < 3; ++axis) {
            int direction = 2 * axis + int(normal[axis] < 0.0);
            sum += weight * axisWeight[axis] * wideProbeTexel(level, probe, direction).rgb;
        }
        weights += weight;
    }
    if (weights <= 0.0 || !veiledValidDiffuseNumber(sum)) return vec4(0.0);

    vec3 edge = min(position, float(wideExtents[level] - 1) - position);
    float margin = min(edge.x, min(edge.y, edge.z));
    float coverage = smoothstep(0.0, 1.0, margin) * clamp(weights, 0.0, 1.0);
    return vec4(sum / weights, coverage);
}

vec4 sampleWideField(vec3 point, vec3 geometricNormal, vec3 shadingNormal) {
    if (!wideFieldPublished() || !veiledValidDiffuseNumber(abs(shadingNormal))
            || dot(shadingNormal, shadingNormal) < 1e-8) return vec4(0.0);

    vec3 receiver = point + geometricNormal * lightReceiverOffset;
    vec3 normal = normalize(shadingNormal);
    vec4 inner = sampleWideLevel(0, receiver, normal);
    if (inner.a >= 1.0) return inner;

    vec4 outer = sampleWideLevel(1, receiver, normal);
    float remaining = (1.0 - inner.a) * outer.a;
    float coverage = inner.a + remaining;
    return coverage > 0.0 ? vec4((inner.rgb * inner.a + outer.rgb * remaining) / coverage, coverage) : vec4(0.0);
}

#endif
