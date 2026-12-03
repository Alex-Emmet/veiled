#ifndef VEILED_CELESTIAL_DIRECT_GLSL
#define VEILED_CELESTIAL_DIRECT_GLSL

#include "/lib/skylight.glsl"
#include "/lib/pipeline/coordinates.glsl"

// Sun and moon irradiance over pi on a surface, split into the shadowed active source and the other source.
void veiledCelestialDirect(vec3 normalView, out vec3 activeLightView, out vec3 primary, out vec3 secondary) {
    vec3 sun = max(dot(normalView, normalize(sunPosition)), 0.0)
        * sunIrradiance(worldDirectionFromView(sunPosition).y);
    vec3 moon = max(dot(normalView, normalize(moonPosition)), 0.0) * moonIrradiance();
    float scale = hasSkylight ? 0.60 * mix(1.0, 0.22, rainStrength) : 0.0;
    bool lunar;
    activeLightView = skyLightDirection(lunar);
    primary = scale * (lunar ? moon : sun);
    secondary = scale * (lunar ? sun : moon);
}

// Upper bound of primary plus secondary over every surface orientation.
float veiledCelestialDirectBound() {
    vec3 total = (hasSkylight ? 0.60 * mix(1.0, 0.22, rainStrength) : 0.0)
        * (sunIrradiance(worldDirectionFromView(sunPosition).y) + moonIrradiance());
    return max(total.r, max(total.g, total.b));
}

#endif
