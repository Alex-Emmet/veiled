#include "/lib/pipeline/features.glsl"
#include "/lib/color.glsl"
#include "/lib/skylight.glsl"
#include "/lib/atmosphere/environment.glsl"

#if defined(LIT) && !defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE)
#include "/lib/atmosphere/immersion.glsl"
#endif

#if defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE) && (defined(VEILED_FORWARD_ALPHA) || defined(VEILED_FORWARD_ADDITIVE))
#define VEILED_FORWARD_ATMOSPHERE
#include "/lib/atmosphere/layers.glsl"
uniform int veiledForwardPass;
#endif

#if defined(HAS_SURFACE_NORMAL) || defined(VEILED_LPV_ACTIVE)
#include "/lib/pipeline/coordinates.glsl"
#endif
#if defined(HAS_SURFACE_NORMAL) && defined(VEILED_SURFACE_SHADOWS)
#include "/lib/lighting/celestial_shadow.glsl"
smooth in vec3 shadowRasterCoord;
#ifdef TERRAIN
in vec3 blockCenterOffset;
#endif
#endif
#if defined(HAS_SURFACE_NORMAL) && defined(DIRECTIONAL_LIGHTING) && defined(VEILED_CLOUD_SHADOWS)
#include "/lib/cloudShadow.glsl"
#endif
#if defined(TERRAIN) || defined(VEILED_LPV_ACTIVE)
#include "/lib/lpv/material.glsl"
#endif
#if defined(LIT) && defined(VEILED_LPV_ACTIVE)
#include "/lib/lpv/sample.glsl"
#endif
#if defined(LIT) && defined(HAS_SURFACE_NORMAL) && defined(VEILED_SECONDARY_LIGHT_ACTIVE)
#if defined(VEILED_REFLECTIONS_ACTIVE) && !defined(VEILED_SURFACE_DEBUG)
#define VEILED_ACTOR_BLOCKERS
#endif
#include "/lib/lpv/secondary_sample.glsl"
#endif
#ifdef VEILED_TAA_ACTIVE
#include "/lib/temporal/validation.glsl"
uniform float viewWidth;
uniform float viewHeight;
#elif defined(VEILED_SURFACE_GUIDE)
#include "/lib/lighting/contact_metadata.glsl"
#endif
#include "/lib/pipeline/geometry_outputs.glsl"

#if defined(VEILED_REFLECTIONS_ACTIVE) && defined(TERRAIN) && defined(LIT) && defined(TEXTURED) && defined(HAS_SURFACE_NORMAL) && !defined(VEILED_SURFACE_DEBUG)
#define VEILED_REFLECTION_RECEIVER
#include "/lib/reflection/trace.glsl"
#endif

in vec4 vertexColor;
#ifdef TEXTURED
uniform sampler2D gtexture;
uniform float alphaTestRef;
in vec2 uv;
#endif
#ifdef LIT
#include "/lib/localLight.glsl"

uniform float ambientLight;
in vec2 lightLevels;
#endif
#if defined(LIT) || defined(VEILED_FORWARD_ATMOSPHERE)
in vec3 viewPosition;
#endif
#ifdef TERRAIN
flat in int material;
#endif
#ifdef HAS_SURFACE_NORMAL
in vec3 viewNormal;
#endif
#ifdef ENTITY
uniform vec4 entityColor;
uniform int entityId;
#include "/lib/lighting/entity_policy.glsl"
#endif
#ifdef SKY
uniform int renderStage;
#endif

#ifdef TEXTURED
vec4 sampleGeometryTexture() {
#ifdef SKY
#ifdef VEILED_DEBUG_CELESTIAL_LOD0
    if (renderStage == MC_RENDER_STAGE_SUN || renderStage == MC_RENDER_STAGE_MOON) {
        return textureLod(gtexture, uv, 0.0);
    }
#endif
#endif
    return texture(gtexture, uv);
}
#endif

void main() {
#ifdef VEILED_REFLECTION_RECEIVER
    vec2 atlasExtent = vec2(textureSize(gtexture, 0));
    float reflectionFootprint = max(length(dFdx(uv) * atlasExtent), length(dFdy(uv) * atlasExtent));
#endif
#ifdef HAS_SURFACE_NORMAL
    vec3 playerPosition = playerPointFromView(viewPosition);
    vec3 positionDx = dFdx(playerPosition);
    vec3 positionDy = dFdy(playerPosition);
    vec3 suppliedWorldNormal = mat3(gbufferModelViewInverse) * viewNormal;
    bool hasNormal = dot(suppliedWorldNormal, suppliedWorldNormal) > 1e-8;
    vec3 normalWorld = hasNormal ? normalize(suppliedWorldNormal) : vec3(0.0);
#ifdef VEILED_SURFACE_SHADOWS
    vec3 shadowDx = dFdx(shadowRasterCoord);
    vec3 shadowDy = dFdy(shadowRasterCoord);
#endif
#if defined(VEILED_SURFACE_SHADOWS) || defined(VEILED_BLOCK_SHADOWS_ACTIVE)
    if (hasNormal) normalWorld = geometricNormal(positionDx, positionDy, normalWorld);
#endif
#elif defined(LIT) && defined(VEILED_LPV_ACTIVE)
    vec3 playerPosition = playerPointFromView(viewPosition);
    vec3 normalWorld = vec3(0.0);
#endif

    vec4 surface = vertexColor;
    float materialAo = 1.0;
#ifdef TEXTURED
    vec4 texel = sampleGeometryTexture();
    surface.rgb *= texel.rgb;
#if defined(TERRAIN) && defined(VEILED_SEPARATE_AO) && !defined(COLOR_ONLY)
    materialAo = clamp(vertexColor.a, 0.0, 1.0);
    surface.a = texel.a;
#else
    surface.a *= texel.a;
#endif
#ifdef SKY
    bool softCelestial = renderStage == MC_RENDER_STAGE_SUN || renderStage == MC_RENDER_STAGE_MOON;
#else
    const bool softCelestial = false;
#endif
    if (surface.a <= 0.0 || (!softCelestial && surface.a < alphaTestRef)) discard;
#endif
#ifdef ENTITY
    if (receivesCelestialEntityLight(entityId)) {
        surface.rgb = mix(surface.rgb, entityColor.rgb, entityColor.a);
    }
#endif
    vec3 albedo = toLinear(surface.rgb);
    vec3 radiance = albedo;
    vec3 contactDirect = vec3(0.0);
    bool reflectiveReceiver = false;
    uint reflectionHistory = 0u;


#ifdef SKY
    if (hasSkylight && isEyeInWater == 0) {
        if (renderStage == MC_RENDER_STAGE_SKY || renderStage == MC_RENDER_STAGE_SUNSET
                || renderStage == MC_RENDER_STAGE_VOID) discard;
#ifdef VEILED_ROUND_SUN
        if (renderStage == MC_RENDER_STAGE_SUN) discard;
#endif
#ifdef VEILED_ROUND_MOON
        if (renderStage == MC_RENDER_STAGE_MOON) discard;
#endif
    }

#ifdef DYNAMIC_SKYLIGHT
    if (!hasSkylight) {
        radiance = 0.13 * albedo;
    } else if (renderStage == MC_RENDER_STAGE_SUN) {
        radiance = 16.0 * albedo;
    } else if (renderStage == MC_RENDER_STAGE_MOON) {
        radiance = 0.25 * albedo;
    } else if (renderStage == MC_RENDER_STAGE_STARS) {
        radiance = 0.057 * albedo;
    } else {
        vec3 nightSky = vec3(0.43, 0.64, 1.0) * ambientNightLight();
        radiance = mix(nightSky * (0.22 + 0.78 * sqrt(luminance(albedo))), albedo, daylight());
    }
#endif
    if (hasSkylight && renderStage == MC_RENDER_STAGE_VOID) radiance = vec3(0.0);
#elif defined LIT
    float skyAccess = lightLevels.y * lightLevels.y;
    vec3 vanillaBlock = vanillaBlockIrradiance(lightLevels.x);
    vec3 localDiffuse = vanillaBlock;
    vec4 volume = vec4(0.0);
#ifdef VEILED_LPV_ACTIVE
    vec3 lightReceiver = playerPosition + normalWorld * lightReceiverOffset;
    volume = sampleLightVolume(lightReceiver);
    localDiffuse = colourOnlyBlockLight(vanillaBlock, volume);
#if defined(HAS_SURFACE_NORMAL) && defined(VEILED_SECONDARY_LIGHT_ACTIVE)
    if (hasNormal) localDiffuse = resolveSecondaryBlockLight(lightReceiver, normalWorld, localDiffuse);
#endif
#endif
    vec3 heldDirect = heldIrradiance(viewPosition);
    vec3 sky = skyIrradiance();
    vec3 skyLight = sky * materialAo;
    float visibility = 1.0;
    bool gradientValid = true;
    vec3 biasDebug = vec3(0.0);

#if defined(HAS_SURFACE_NORMAL) && defined(DIRECTIONAL_LIGHTING)
    bool receiver = hasNormal;
#ifdef ENTITY
    receiver = receiver && receivesCelestialEntityLight(entityId);
#endif

    if (receiver) {
        vec3 normalView = normalize(viewNormal);
        vec3 sun = max(dot(normalView, normalize(sunPosition)), 0.0)
            * sunIrradiance();
        vec3 moon = max(dot(normalView, normalize(moonPosition)), 0.0)
            * moonIrradiance();

        float directionalScale = hasSkylight
            ? 0.60 * mix(1.0, 0.22, rainStrength)
            : 0.0;

        bool lunar;
        vec3 activeLightView = skyLightDirection(lunar);
        vec3 primary = directionalScale * (lunar ? moon : sun);
        vec3 secondary = directionalScale * (lunar ? sun : moon);

        if (max(max(primary.r, primary.g), primary.b) > 0.0) {
#ifdef VEILED_SURFACE_SHADOWS
            float phase = 0.35;
#if defined(VEILED_TAA_ACTIVE) && defined(OPAQUE_CONTACT_RECEIVER)
            vec2 previousJitter;
            if (taaPreviousDescriptor(ivec2(viewWidth, viewHeight), previousJitter)) {
                phase += 2.39996323 * float(frameCounter & 63);
            }
#endif
            vec3 center = playerPosition;
            bool fullCube = false;
#ifdef TERRAIN
            center += blockCenterOffset;
            fullCube = materialFullCube(materialRecord(material));
#endif
            visibility *= celestialMapVisibility(playerPosition, normalWorld,
                worldDirectionFromView(activeLightView), shadowRasterCoord,
                positionDx, positionDy, shadowDx, shadowDy, center, fullCube,
                phase, gradientValid, biasDebug);
#endif
#ifdef VEILED_CLOUD_SHADOWS
            visibility *= cloudTransmissionForSurface(
                viewPosition, activeLightView
            );
#endif
        }

        skyLight = 0.68 * sky * materialAo + secondary + primary * visibility;
        contactDirect = albedo * skyAccess * primary * visibility;
    }
#endif

    radiance *= skyLight * skyAccess + materialAo * (localDiffuse + vec3(ambientLight)) + heldDirect;
#ifdef VEILED_REFLECTION_RECEIVER
    if (hasNormal && isEyeInWater <= 1) {
#ifdef COLOR_ONLY
        const bool transparent = true;
#else
        const bool transparent = false;
#endif
        float retainedDiffuse;
        reflectiveReceiver = veiledBlendReflection(material, uv, log2(max(reflectionFootprint, 1.0)),
            playerPosition, normalWorld, worldDirectionFromView(viewPosition), transparent, radiance, surface.a,
            reflectionHistory, retainedDiffuse);
        contactDirect *= retainedDiffuse;
    }
#endif
#ifdef EMISSIVE_BLOCKS
#ifdef TERRAIN
    uint glow = materialGlow(materialRecord(material));
    if (glow != 0u) {
        float emission = glow == 2u ? 2.4 : 3.3 * smoothstep(0.30, 0.72, luminance(albedo));
        radiance += albedo * emission;
    }
#endif
#endif
#ifndef VEILED_LAYERED_ATMOSPHERE_ACTIVE
    if (isImmersed()) {
        vec3 source = isEyeInWater == 1
            ? vec3(0.05, 0.17, 0.25) * (sky * skyAccess + localDiffuse + heldDirect)
            : toLinear(fogColor);
        radiance = mix(source, radiance, immersionTransmittance(viewPosition));
    }
#endif
#if VEILED_RENDER_DEBUG == 1
    radiance = vec3(visibility, visibility, gradientValid ? visibility : 0.0);
#elif VEILED_RENDER_DEBUG == 11
    radiance = biasDebug;
#elif VEILED_RENDER_DEBUG == 2
    radiance = vec3(materialAo);
#elif VEILED_RENDER_DEBUG == 3
    radiance = vec3(lightLevels.x, lightLevels.y, 0.0);
#elif VEILED_RENDER_DEBUG == 4
    radiance = volume.rgb;
#elif VEILED_RENDER_DEBUG == 5
    radiance = vec3(volume.a);
#elif VEILED_RENDER_DEBUG == 12
    radiance = vec3(0.0);
#ifdef TERRAIN
    if (materialIsUnknown(materialRecord(material))) radiance = vec3(1.0, 0.0, 1.0);
#endif
#elif VEILED_RENDER_DEBUG == 6 && defined(VEILED_LPV_ACTIVE)
    ivec3 cell = ivec3(floor(lpvPosition(playerPosition)));
    radiance = vec3(0.0);
    if (lpvInside(cell) && lpvMatches(sampledLpvState(0), sampledLpvState(1), frameCounter)) {
        uint word = sampledMaterial(cell);
        radiance = vec3(float(materialFaces(word)) / 63.0,
            luminance(materialEmission(word)), sampledLpvLight(cell).a / 16.0);
    }
#endif
#endif

    vec4 metadata = vec4(0.0);
    vec4 direct = vec4(0.0);
    float reactive = 1.0;
#if defined(VEILED_HAND) && defined(METADATA_OUTPUT)
    metadata = vec4(viewPosition, -1.0);
#endif
#ifdef SKY
    reactive = 0.0;
#endif
#if defined(VEILED_SURFACE_GUIDE) && defined(OPAQUE_CONTACT_RECEIVER) && defined(HAS_SURFACE_NORMAL)
    if (hasNormal) {
        metadata = vec4(encodeOctNormal(normalWorld), gl_FragCoord.z, 1.0);
        direct = vec4(contactDirect, 1.0);
        reactive = 0.0;
    }
#endif
    if (reflectiveReceiver) {
        if (metadata.w == 1.0 && reflectionHistory != 0u) metadata.w = float(reflectionHistory);
        else reactive = 1.0;
    }
#ifdef VEILED_ACTOR_BLOCKERS
    if (veiledActorShadowReactive) reactive = 1.0;
#endif
#if defined(VEILED_FORWARD_ATMOSPHERE) && !defined(VEILED_SURFACE_DEBUG) && VEILED_RENDER_DEBUG != 10
    if (veiledForwardPass != 0) {
        FogResult transfer = forwardAtmosphere(viewPosition, gl_FragCoord.xy);
#ifdef VEILED_FORWARD_ALPHA
        radiance = applyAtmosphere(transfer, radiance);
        direct = vec4(transfer.signedShaft, 0.0, 0.0, surface.a);
#else
        radiance *= transfer.transmittance;
#endif
    }
#endif
    writeGeometryOutputs(vec4(radiance, surface.a), direct, metadata, reactive);
}
