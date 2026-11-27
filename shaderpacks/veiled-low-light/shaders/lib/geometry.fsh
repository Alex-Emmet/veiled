#include "/lib/color.glsl"
#include "/lib/skylight.glsl"

/* RENDERTARGETS: 0 */

in vec4 vertexColor;
#ifdef TEXTURED
uniform sampler2D gtexture;
in vec2 uv;
#endif
#ifdef LIT
uniform float far;
uniform float ambientLight;
uniform int isEyeInWater;
in vec2 lightLevels;
in vec3 viewPosition;
#endif
#ifdef TERRAIN
uniform vec3 sunPosition;
uniform vec3 moonPosition;
flat in int material;
in vec3 viewNormal;
#endif
#ifdef SKY
uniform int renderStage;
#endif

void main() {
    vec4 surface = vertexColor;
#ifdef TEXTURED
    surface *= texture(gtexture, uv);
#endif
    vec3 albedo = toLinear(surface.rgb);
    vec3 radiance = albedo;

#ifdef SKY
    if (!hasSkylight) {
        radiance = 0.13 * albedo;
    } else if (renderStage == MC_RENDER_STAGE_SUN) {
        radiance = 16.0 * albedo;
    } else if (renderStage == MC_RENDER_STAGE_MOON) {
        radiance = 0.25 * albedo;
    } else if (renderStage == MC_RENDER_STAGE_STARS) {
        radiance = 0.057 * albedo;
    } else {
        vec3 nightSky = vec3(0.43, 0.64, 1.0) * moonlight();
        radiance = mix(nightSky * (0.22 + 0.78 * sqrt(luminance(albedo))), albedo, daylight());
        if (renderStage == MC_RENDER_STAGE_VOID) radiance = vec3(0.0);
    }
#elif defined LIT
    float skyAccess = lightLevels.y * lightLevels.y;
    float localLight = pow(lightLevels.x, 3.5) * 1.3;
    vec3 sky = skyIrradiance();
    float direction = 1.0;
#ifdef TERRAIN
    vec3 normal = normalize(viewNormal);
    float dayFacing = max(dot(normal, normalize(sunPosition)), 0.0);
    float moonFacing = max(dot(normal, normalize(moonPosition)), 0.0);
    direction = 0.68 + 0.60 * mix(moonFacing, dayFacing, daylight());
#endif
    radiance *= sky * (skyAccess * direction)
        + localLight * vec3(1.0, 0.73, 0.47) + vec3(ambientLight);
#ifdef TERRAIN
    if (material == 10001 || material == 10002) {
        float emission = material == 10002 ? 2.4 : 3.3 * smoothstep(0.30, 0.72, luminance(albedo));
        radiance += albedo * emission;
    }
#endif
    float distanceToCamera = length(viewPosition);
    if (isEyeInWater == 1) {
        float transmission = exp(-0.065 * distanceToCamera);
        radiance = mix(vec3(0.05, 0.17, 0.25) * (sky * skyAccess + localLight),
            radiance, transmission);
    } else {
        float haze = smoothstep(0.72, 1.0, distanceToCamera / max(far, 1.0));
        radiance = mix(radiance, sky * skyAccess * 0.22, haze);
    }
#elif defined CLOUDS
    radiance *= skyIrradiance() * 0.65;
#endif

    gl_FragData[0] = vec4(radiance, surface.a);
}
