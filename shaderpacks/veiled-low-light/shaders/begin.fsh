#version 330 compatibility
#include "/lib/pipeline/features.glsl"
#include "/lib/pipeline/resources.glsl"
#include "/lib/color.glsl"
#include "/lib/skylight.glsl"

#ifdef VEILED_ROUND_MOON
#include "/lib/moon.glsl"
#endif

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 background;

#include "/lib/pipeline/depth.glsl"
uniform mat4 gbufferModelViewInverse;
uniform vec3 skyColor;
#include "/lib/atmosphere/environment.glsl"
in vec2 uv;

void main() {
    background = vec4(toLinear(fogColor), 1.0);
    if (!hasSkylight || isEyeInWater != 0) return;

    vec3 view = normalize(viewPointAtDepth(uv, 0.5));
    float elevation = (mat3(gbufferModelViewInverse) * view).y;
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

    vec3 sun = normalize(sunPosition);
    float sunElevation = (mat3(gbufferModelViewInverse) * sun).y;
    float towardSun = max(dot(view, sun), 0.0);
#ifdef DYNAMIC_SKYLIGHT
    float twilight = (1.0 - smoothstep(0.02, 0.24, abs(sunElevation)))
        * smoothstep(-0.12, -0.01, sunElevation) * (1.0 - rainStrength);
    sky += vec3(0.31, 0.105, 0.035) * twilight * pow(towardSun, 8.0);
#endif
#ifdef VEILED_ROUND_SUN
    const float sunEdge = cos(radians(3.0));
    float pixel = max(fwidth(towardSun), 0.00001);
    float disc = smoothstep(sunEdge - pixel, sunEdge + pixel, towardSun);
    float limb = sqrt(clamp((towardSun - sunEdge) / (1.0 - sunEdge), 0.0, 1.0));
    float visible = smoothstep(-0.05, 0.01, sunElevation) * (1.0 - rainStrength);
    vec3 sunColor = mix(vec3(1.0, 0.57, 0.30), vec3(1.0, 0.94, 0.82), smoothstep(0.0, 0.45, sunElevation));
    sky += sunColor * visible * (disc * mix(8.0, 16.0, limb) + 0.11 * pow(towardSun, 96.0));
#endif
#ifdef VEILED_ROUND_MOON
    if (moonPhase != 4) {
        vec3 sightWorld = normalize(mat3(gbufferModelViewInverse) * view);
        vec3 moonWorld =
            normalize(mat3(gbufferModelViewInverse) * moonPosition);
        vec4 moon = roundMoon(sightWorld, moonWorld);
        sky = mix(sky, moon.rgb, moon.a);
    }
#endif
    background = vec4(sky, 1.0);
}
