#ifndef VEILED_SKY_RADIANCE_GLSL
#define VEILED_SKY_RADIANCE_GLSL

#include "/lib/color.glsl"
#include "/lib/pipeline/coordinates.glsl"
#include "/lib/atmosphere/environment.glsl"
#include "/lib/lighting/celestial_color.glsl"
#ifdef VEILED_ROUND_MOON
#include "/lib/moon.glsl"
#endif

uniform vec3 skyColor;

vec3 evaluateSkyRadiance(vec3 worldDirection, float sunDotPixelWidth, float moonRadiusPixelWidth) {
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
    const float sunEdge = cos(radians(3.0));
    float pixel = max(sunDotPixelWidth, 0.00001);
    float disc = smoothstep(sunEdge - pixel, sunEdge + pixel, towardSun);
    float limb = sqrt(clamp((towardSun - sunEdge) / (1.0 - sunEdge), 0.0, 1.0));
    float visible = smoothstep(-0.05, 0.01, sunElevation) * (1.0 - rainStrength);
    vec3 sunColor = veiledSunColor(sunElevation);
    sky += sunColor * visible * (disc * mix(8.0, 16.0, limb) + 0.11 * pow(towardSun, 96.0));
#endif
#ifdef VEILED_ROUND_MOON
    if (currentMoonPhase() != 4) {
        vec4 moon = roundMoon(worldDirection, worldDirectionFromView(moonPosition), moonRadiusPixelWidth);
        sky = mix(sky, moon.rgb, moon.a);
    }
#endif
    return sky;
}

#endif
