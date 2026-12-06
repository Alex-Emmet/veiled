#ifndef VEILED_MATERIAL_RECEIVER_GLSL
#define VEILED_MATERIAL_RECEIVER_GLSL

#include "/lib/reflection/surface.glsl"
#include "/lib/pipeline/coordinates.glsl"
#include "/lib/atmosphere/sky.glsl"

vec3 veiledPhysicalDiffuse(VeiledPhysicalMaterial material, vec3 normal, vec3 outgoing) {
    if (material.kind == 2) return vec3(0.0);
    return material.baseColor * (1.0 - veiledGgxReflectance(material, dot(normal, outgoing)));
}

vec3 veiledPhysicalCelestial(VeiledPhysicalMaterial material, vec3 normal, vec3 outgoing,
        vec3 visibility, float skyAccess, out bool valid) {
    valid = true;
#ifdef DIRECTIONAL_LIGHTING
    if (!hasSkylight || skyAccess == 0.0 || material.alpha < veiledMinGgxAlpha) return vec3(0.0);
    vec3 sun = worldDirectionFromView(sunPosition);
    vec3 moon = worldDirectionFromView(moonPosition);
    bool lunar;
    skyLightDirection(lunar);
    bool sunValid, moonValid;
    vec3 sunResponse = veiledGgxBrdf(material, normal, outgoing, sun, sunValid) * max(dot(normal, sun), 0.0);
    vec3 moonResponse = veiledGgxBrdf(material, normal, outgoing, moon, moonValid) * max(dot(normal, moon), 0.0);
    valid = sunValid && moonValid;
    float scale = veiledCelestialSpecularScale() * skyAccess;
    return scale * (sunResponse * sunIrradiance(sun.y) * (lunar ? vec3(1.0) : visibility)
        + moonResponse * moonIrradiance() * (lunar ? visibility : vec3(1.0)));
#else
    return vec3(0.0);
#endif
}

struct VeiledReceiverTerms {
    vec3 diffuseMultiplier;
    vec3 emission;
    vec3 directSpecular;
    bool directValid;
    uint analyticalEmitters;
};

VeiledReceiverTerms veiledReceiverTerms(VeiledPhysicalMaterial material, vec3 normal, vec3 outgoing,
        vec3 visibility, float skyAccess, vec3 localSpecular) {
    if (material.kind == 0) {
        return VeiledReceiverTerms(vec3(1.0), vec3(0.0), vec3(0.0), true, 0u);
    }

    bool valid;
    vec3 celestial = veiledPhysicalCelestial(material, normal, outgoing, visibility, skyAccess, valid);
    uint emitters = 0u;
#ifdef DIRECTIONAL_LIGHTING
    if (valid && hasSkylight && skyAccess > 0.0 && material.alpha >= veiledMinGgxAlpha) emitters = veiledSkyCelestialDiscs;
#endif
    return VeiledReceiverTerms(
        mix(vec3(1.0), veiledPhysicalDiffuse(material, normal, outgoing), material.coverage),
        material.coverage * material.emission,
        material.coverage * (localSpecular + (valid ? celestial : vec3(0.0))),
        valid, emitters);
}

#endif
