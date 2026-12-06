#ifndef VEILED_SKYLIGHT_GLSL
#define VEILED_SKYLIGHT_GLSL

#include "/lib/color.glsl"
#include "/lib/lighting/celestial_color.glsl"
#include "/lib/lighting/units.glsl"

uniform float sunAngle;
uniform float rainStrength;
uniform int moonPhase;
uniform int veiledPanoramaMoonPhase;
uniform bool hasSkylight;

#ifdef VEILED_NEEDS_SHADOW_MAP
uniform vec3 shadowLightPosition;
#endif
uniform vec3 sunPosition;
uniform vec3 moonPosition;

float daylight() {
    float elevation = sin(6.2831853 * sunAngle);
    return smoothstep(-0.12, 0.28, elevation);
}

int currentMoonPhase() {
    return veiledPanoramaMoonPhase == 0 ? moonPhase : veiledPanoramaMoonPhase - 1;
}

float moonPhaseAngle() {
    return float(currentMoonPhase()) * 0.78539816;
}

float moonIlluminatedFraction() {
    return currentMoonPhase() == 4 ? 0.0 : 0.5 + 0.5 * cos(moonPhaseAngle());
}

float directMoonlight() {
    float elevation = max(-sin(6.2831853 * sunAngle), 0.0);
    return 0.020 * pow(moonIlluminatedFraction(), 1.5) * sqrt(elevation);
}

float ambientNightLight() {
    return 0.0015 + 0.70 * directMoonlight();
}

const vec3 daySkyColor = vec3(1.15, 1.22, 1.30);
const vec3 nightSkyColor = vec3(0.75, 0.93, 1.14);

vec3 skyIrradiance() {
    if (!hasSkylight) return vec3(0.0);
#ifdef DYNAMIC_SKYLIGHT
    return mix(ambientNightLight() * nightSkyColor, daySkyColor, daylight())
        * mix(1.0, 0.40, rainStrength);
#else
    return vec3(1.0);
#endif
}

vec3 sunIrradiance(float sunElevation) {
    vec3 color = veiledSunColor(sunElevation);
    return color * (luminance(daySkyColor) / luminance(color)) * daylight() * mix(1.0, 0.40, rainStrength);
}

vec3 moonIrradiance() {
    return nightSkyColor * directMoonlight() * mix(1.0, 0.40, rainStrength);
}

float veiledCelestialSpecularScale() {
    return veiledPi * 0.60 * mix(1.0, 0.22, rainStrength);
}

vec3 skyLightDirection(out bool lunar) {
#ifdef VEILED_NEEDS_SHADOW_MAP
    vec3 direction = normalize(shadowLightPosition);
    lunar = dot(direction, normalize(moonPosition)) > 0.5;
    return direction;
#else
    lunar = sunAngle >= 0.5;
    return normalize(lunar ? moonPosition : sunPosition);
#endif
}

#endif
