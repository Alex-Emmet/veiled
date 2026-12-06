#ifndef VEILED_SKY_RADIANCE_GLSL
#define VEILED_SKY_RADIANCE_GLSL

#include "/lib/color.glsl"
#include "/lib/pipeline/coordinates.glsl"
#include "/lib/atmosphere/environment.glsl"
#include "/lib/lighting/celestial_color.glsl"
#include "/lib/moon.glsl"

uniform vec3 skyColor;

const uint veiledSkySunDisc = 1u;
const uint veiledSkyMoonDisc = 2u;
const uint veiledSkyCelestialDiscs = veiledSkySunDisc | veiledSkyMoonDisc;

vec3 evaluateSkyRadiance(vec3 worldDirection, float sunDotPixelWidth, float moonRadiusPixelWidth,
        uint emitters, bool sampledCelestial) {
    if (!hasSkylight) return toLinear(fogColor);

    float elevation = worldDirection.y;
#ifdef DYNAMIC_SKYLIGHT
    float day = daylight();
    vec3 night = ambientNightLight() * vec3(0.14, 0.22, 0.38);
#else
    const float day = 1.0;
    const vec3 night = vec3(0.0);
#endif
    vec3 zenith = mix(night, toLinear(skyColor), day);
    vec3 horizon = mix(night * 1.35, toLinear(fogColor), day);
    vec3 lowerSky = mix(night * 0.5, horizon * 0.70, day);
    vec3 sky = mix(horizon, zenith, smoothstep(0.0, 0.56, elevation));
    sky = mix(sky, lowerSky, smoothstep(0.0, 0.36, -elevation));

    vec3 sun = worldDirectionFromView(sunPosition);
    float sunElevation = sun.y;
    float towardSun = max(dot(worldDirection, sun), 0.0);
#ifdef DYNAMIC_SKYLIGHT
    float twilight = (1.0 - smoothstep(0.02, 0.24, abs(sunElevation)))
        * smoothstep(-0.12, -0.01, sunElevation) * (1.0 - rainStrength);
    sky += vec3(0.31, 0.105, 0.035) * twilight * pow(towardSun, 8.0);
#endif
#ifdef VEILED_ROUND_SUN
    const bool primarySun = true;
#else
    // Sampled paths still own the disc that Minecraft's sun sprite draws in the primary view.
    const bool primarySun = false;
#endif
    const float sunEdge = cos(radians(3.0));
    float pixel = max(sunDotPixelWidth, 0.00001);
    float disc = smoothstep(sunEdge - pixel, sunEdge + pixel, towardSun);
    float limb = sqrt(clamp((towardSun - sunEdge) / (1.0 - sunEdge), 0.0, 1.0));
    float visible = smoothstep(-0.05, 0.01, sunElevation) * (1.0 - rainStrength);
    vec3 sunColor = veiledSunColor(sunElevation);
    if (primarySun && !sampledCelestial) sky += sunColor * visible * 0.11 * pow(towardSun, 96.0);
    if ((emitters & veiledSkySunDisc) != 0u && (primarySun || sampledCelestial)) {
        vec3 discRadiance = sampledCelestial
            ? veiledCelestialSpecularScale() * sunIrradiance(sunElevation)
                * mix(0.6, 1.2, limb) / (2.0 * veiledPi * (1.0 - sunEdge))
            : sunColor * visible * mix(8.0, 16.0, limb);
        sky += disc * discRadiance;
    }
    if ((emitters & veiledSkyMoonDisc) != 0u && currentMoonPhase() != 4) {
        vec3 moonDirection = worldDirectionFromView(moonPosition);
        if (sampledCelestial) {
            const float edge = cos(radians(2.7));
            float angularWidth = moonRadiusPixelWidth * sin(radians(2.7));
            float width = max(sin(radians(2.7)) * angularWidth + 0.5 * angularWidth * angularWidth, 0.00001);
            float disc = smoothstep(edge - width, edge + width, dot(worldDirection, moonDirection));
            // The profile integral over solid angle keeps moonIrradiance as the disc's total energy.
            float integral = veiledMoonProfileSolidAngleIntegral(currentMoonPhase());
            if (integral > 0.0) {
                sky += disc * veiledCelestialSpecularScale() * moonIrradiance()
                    * veiledMoonProfile(moonDiscPoint(worldDirection, moonDirection)) / integral;
            }
        } else {
#ifdef VEILED_ROUND_MOON
            vec4 moon = roundMoon(worldDirection, moonDirection, moonRadiusPixelWidth);
            sky = mix(sky, moon.rgb, moon.a);
#endif
        }
    }
    return sky;
}

#endif
