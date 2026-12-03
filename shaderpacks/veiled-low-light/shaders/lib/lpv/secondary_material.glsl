#ifndef VEILED_SECONDARY_MATERIAL_GLSL
#define VEILED_SECONDARY_MATERIAL_GLSL

#include "/lib/reflection/surface.glsl"

vec3 secondaryDiffuseRetention(VeiledPhysicalMaterial material) {
    // Matte and legacy reflectors retain the previous diffuse seed.
    if (material.kind == 0) return vec3(1.0);
    if (material.kind == 2) return vec3(1.0 - material.coverage);

    vec2 basis = material.alpha < veiledMinGgxAlpha
        ? vec2(1.0 / 21.0, 1.0) : veiledAverageGgxBasis(material.lookup, material.alpha);
    vec3 reflectance = mix(vec3(basis.x), vec3(basis.y), material.f0);
    vec3 diffuse = material.baseColor * (1.0 - clamp(reflectance, 0.0, 1.0));
    return mix(vec3(1.0), diffuse, material.coverage);
}

vec3 secondaryMappedDiffuseRetention(int materialId, VeiledPhysicalMaterial material, vec2 uv) {
    vec4 controls = veiledSurfaceAtlasControls(materialId, uv, 0.0);
    vec2 tangentNormal;
    veiledApplyMaterialMap(material, controls, tangentNormal);
    return secondaryDiffuseRetention(material);
}

#endif
