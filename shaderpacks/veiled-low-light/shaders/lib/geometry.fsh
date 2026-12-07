#include "/lib/pipeline/features.glsl"
#if defined(VEILED_BLOCK_SHADOWS_ACTIVE) && defined(MC_GL_ARB_gpu_shader5)
#extension GL_ARB_gpu_shader5 : require
#define VEILED_DIRECT_PRECISE_BOUNDS
#endif
#include "/lib/color.glsl"
#include "/lib/optics/coverage.glsl"
#include "/lib/skylight.glsl"
#include "/lib/atmosphere/environment.glsl"

#if defined(LIT) && !defined(VEILED_LAYERED_ATMOSPHERE_ACTIVE)
#include "/lib/atmosphere/immersion.glsl"
#include "/lib/optics/water_primary.glsl"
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
#if defined(TERRAIN) || defined(VEILED_ITEM_SURFACE) || defined(VEILED_LPV_ACTIVE)
#include "/lib/lpv/material.glsl"
#endif
#if defined(VEILED_SURFACE_RESPONSE_ACTIVE) && defined(LIT) && defined(TEXTURED) && defined(HAS_SURFACE_NORMAL) && !defined(VEILED_SURFACE_DEBUG)
#if defined(TERRAIN) || defined(VEILED_ITEM_SURFACE)
#define VEILED_SURFACE_RECEIVER
#ifdef VEILED_REFLECTIONS_ACTIVE
#define VEILED_REFLECTION_RECEIVER
#endif
#endif
#endif
#if defined(VEILED_ACTOR_AMBIENT_OCCLUSION_ACTIVE) && defined(ENTITY) && !defined(VEILED_FORWARD_ALPHA) && !defined(VEILED_FORWARD_ADDITIVE)
#define VEILED_ACTOR_AMBIENT_RECEIVER
#endif
#ifdef LIT
#if defined(HAS_SURFACE_NORMAL) && defined(VEILED_ACTOR_SHADOWS_ACTIVE) && !defined(VEILED_SURFACE_DEBUG)
#define VEILED_ACTOR_BLOCKERS
#endif
#include "/lib/lighting/surface.glsl"
#endif
#ifdef VEILED_TAA_ACTIVE
#include "/lib/temporal/validation.glsl"
uniform float viewWidth;
uniform float viewHeight;
#elif defined(VEILED_SURFACE_GUIDE)
#include "/lib/lighting/contact_metadata.glsl"
#endif
#if defined(VEILED_TAA_ACTIVE) && defined(VEILED_HAND)
#include "/lib/temporal/hand.glsl"
uniform bool veiledHandGuidance;
#endif
#if defined(VEILED_TEMPORAL_MOTION_ACTIVE) && defined(ENTITY) && !defined(VEILED_FORWARD_ALPHA) && !defined(VEILED_FORWARD_ADDITIVE)
#include "/lib/temporal/actor.glsl"
flat in float actorOwner;
in vec4 actorPreviousClip;
in float actorPreviousDepth;
in vec3 actorPreviousNormal;
#endif
#include "/lib/pipeline/geometry_outputs.glsl"

#ifdef VEILED_SURFACE_RECEIVER
#include "/lib/material/receiver.glsl"
#endif
#ifdef VEILED_REFLECTION_RECEIVER
#include "/lib/reflection/trace.glsl"
#if defined(VEILED_WATER_REFRACTION_ACTIVE) && defined(VEILED_WATER_GEOMETRY)
#define VEILED_SAMPLE_WATER_REFRACTION
#include "/lib/optics/water_refraction.glsl"
#endif
#endif
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
#include "/lib/lighting/optical_history_ready.glsl"
#endif
#if defined(VEILED_DIRECT_LIGHT_HISTORY_ACTIVE) && defined(TERRAIN) && defined(OPAQUE_CONTACT_RECEIVER) && VEILED_RENDER_DEBUG == 0
#define VEILED_LOCAL_HISTORY_RECEIVER
#include "/lib/lighting/local_history_descriptor.glsl"
#ifdef VEILED_REFLECTIONS_ACTIVE
bool veiledAuthoredMatteReceiver(int materialId) {
    vec3 reflection = veiledConstantReflection(materialId);
    return veiledPhysicalMaterial(materialId).kind == 0
        && veiledReflectionSprites(materialId).y == 0 && reflection.x + reflection.y == 0.0;
}
#endif
#endif

in vec4 vertexColor;
#ifdef TEXTURED
uniform sampler2D gtexture;
uniform float alphaTestRef;
in vec2 uv;
#endif
#ifdef LIT
in vec2 lightLevels;
#endif
#if defined(LIT) || defined(VEILED_FORWARD_ATMOSPHERE)
in vec3 viewPosition;
#endif
#ifdef TERRAIN
flat in int material;
#elif defined(VEILED_ITEM_SURFACE)
uniform int currentRenderedItemId;
#endif
#ifdef HAS_SURFACE_NORMAL
in vec3 viewNormal;
#endif
#ifdef ENTITY
uniform vec4 entityColor;
uniform int entityId;
#include "/lib/lighting/entity_policy.glsl"
#endif
#if defined(SKY) || defined(TERRAIN)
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
#ifdef TERRAIN
    int surfaceMaterial = material;
#elif defined(VEILED_ITEM_SURFACE)
    int surfaceMaterial = currentRenderedItemId;
#endif
#ifdef VEILED_SURFACE_RECEIVER
    vec2 atlasExtent = vec2(textureSize(gtexture, 0));
    vec2 uvDx = dFdx(uv);
    vec2 uvDy = dFdy(uv);
    float reflectionFootprint = max(length(uvDx * atlasExtent), length(uvDy * atlasExtent));
    float materialLod = log2(max(reflectionFootprint, 1.0));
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
#elif defined(LIT)
#ifdef VEILED_LPV_ACTIVE
    vec3 playerPosition = playerPointFromView(viewPosition);
#else
    vec3 playerPosition = vec3(0.0);
#endif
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
#ifdef TERRAIN
    bool cutoutTerrain = renderStage == MC_RENDER_STAGE_TERRAIN_CUTOUT
        || renderStage == MC_RENDER_STAGE_TERRAIN_CUTOUT_MIPPED;
    if (cutoutTerrain) {
        if (!veiledCoveredByCutout(texel.a, veiledTerrainCutout)) discard;
    } else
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
#ifdef VEILED_ACTOR_AMBIENT_RECEIVER
    vec3 contactAmbient = vec3(0.0);
#endif
    bool reflectiveReceiver = false;
    vec3 reflectionVirtualPoint = vec3(0.0);
    uint reflectionPlanarKey = 0u;
    uint reflectionStatus = VEILED_TRACE_CLEAR_SEGMENT;
    bool reflectionTerminal = false;
    bool reconstructReflection = false;
    vec4 rawReflection = vec4(0.0);
    vec4 localAlbedo = vec4(0.0);
    vec4 localReceiver = vec4(0.0);
    vec4 reflectionGuide = vec4(0.0);
    vec4 reflectionPath = vec4(0.0);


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
    vec4 volume;
    vec3 localDiffuse;
    vec3 localIndirect = vec3(0.0);
#if defined(VEILED_SURFACE_RECEIVER) || (defined(VEILED_BLOCK_SHADOWS_ACTIVE) && defined(HAS_SURFACE_NORMAL))
    VeiledPhysicalMaterial physical = veiledPhysicalMaterial(0);
    vec3 shadingNormal = normalWorld;
    vec3 incident = vec3(0.0);
#ifdef VEILED_SURFACE_RECEIVER
#if VEILED_RENDER_DEBUG == 33
    uint materialStatus = VEILED_RECEIVER_MATTE;
#endif
#ifdef VEILED_ITEM_SURFACE
    bool hasSurfaceMaterial = surfaceMaterial != 0
        && (veiledReflectionSprites(surfaceMaterial).y == 0 || veiledReflectionBlockAtlas != 0);
#else
    const bool hasSurfaceMaterial = true;
#endif
    if (hasSurfaceMaterial && hasNormal && isEyeInWater <= 1) {
        shadingNormal = normalize(suppliedWorldNormal);
        if (dot(shadingNormal, normalWorld) <= 0.0) shadingNormal = normalWorld;
        incident = worldDirectionFromView(viewPosition);
        if (dot(incident, normalWorld) < 0.0) {
            physical = veiledPhysicalMaterial(surfaceMaterial);
            if (physical.lookup == veiledMappedMaterialLookup) {
                vec2 mappedNormal;
                vec4 controls = veiledReflectionBlockAtlas != 0
                    ? veiledSurfaceAtlasControls(surfaceMaterial, uv, materialLod) : vec4(0.0);
                if (veiledApplyMaterialMap(physical, controls, mappedNormal)) {
                    vec4 tangentFrame = veiledTangentFrame(shadingNormal, positionDx, positionDy, uvDx, uvDy);
                    vec3 perturbed = veiledMappedNormal(shadingNormal, tangentFrame, mappedNormal);
                    if (dot(perturbed, normalWorld) > 0.0 && dot(perturbed, incident) < 0.0) shadingNormal = perturbed;
                }
#if VEILED_RENDER_DEBUG == 33
                materialStatus = physical.kind == 0 ? VEILED_RECEIVER_MAP_UNAVAILABLE : VEILED_RECEIVER_MATERIAL_VALID;
#endif
            }
#if VEILED_RENDER_DEBUG == 33
            if (physical.kind != 0) materialStatus = VEILED_RECEIVER_MATERIAL_VALID;
#endif
        }
    }
#endif
    vec3 localSpecular = vec3(0.0);
#endif
#if defined(VEILED_BLOCK_SHADOWS_ACTIVE) && defined(HAS_SURFACE_NORMAL)
    float lanternReplacementWeight = 0.0;
    bool deferLocal = false;
#ifdef VEILED_LOCAL_HISTORY_RECEIVER
    vec3 lightingPoint = playerPosition + normalWorld * lightReceiverOffset;
    ivec3 receiverCell = ivec3(floor(lpvPosition(playerPosition - normalWorld * lightReceiverOffset)));
    deferLocal = hasNormal && surface.a >= 1.0 && physical.kind == 0
#ifdef VEILED_REFLECTIONS_ACTIVE
        && veiledAuthoredMatteReceiver(surfaceMaterial)
#endif
        && surfaceMaterial >= 0 && uint(surfaceMaterial) <= VEILED_SCENE_ID_MASK
        && renderStage == MC_RENDER_STAGE_TERRAIN_SOLID && veiledLocalHistoryView()
        && directScenePublished(frameCounter) && directCoverageMargin(lightingPoint) > directFadeStart
        && opticalCellKnown(receiverCell) && opticalMaterialId(receiverCell) == uint(surfaceMaterial);
    if (deferLocal) {
        localAlbedo = vec4(albedo, materialAo);
#ifdef VEILED_SHARED_OPTICAL_HISTORY_ACTIVE
        localReceiver = vec4(-float(VEILED_LOCAL_HISTORY_RECEIVER_BIT | uint(surfaceMaterial)),
            encodeOctNormal(shadingNormal), lightLevels.x);
#else
        localReceiver = vec4(encodeOctNormal(shadingNormal),
            float(VEILED_LOCAL_HISTORY_RECEIVER_BIT | uint(surfaceMaterial)), lightLevels.x);
#endif
    }
#endif
    if (deferLocal) {
        volume = vec4(0.0);
        localDiffuse = vec3(0.0);
    } else if (hasNormal) {
        DirectLightReceiver receiver = DirectLightReceiver(normalWorld, shadingNormal, -incident, physical);
        DirectLightEvaluation evaluation = evaluateDirectLightAtSurface(
            playerPosition + normalWorld * lightReceiverOffset, receiver, true, directPrimaryActorScope,
            veiledPixelDirectSampling(ivec2(gl_FragCoord.xy)));
        const bool requireVolumeDiagnostic = VEILED_RENDER_DEBUG == 4 || VEILED_RENDER_DEBUG == 5;
        localDiffuse = veiledComposeBlockLight(evaluation, lightLevels, playerPosition, normalWorld, shadingNormal,
            requireVolumeDiagnostic, volume);
        localSpecular = evaluation.coveredSpecularRadiance;
        localIndirect = evaluation.coveredIndirectOverPi;
        lanternReplacementWeight = evaluation.replacementWeight;
    } else {
        localDiffuse = veiledSurfaceBlockLight(lightLevels, playerPosition, normalWorld, volume);
    }
#if VEILED_RENDER_DEBUG == 23
    vec3 directDebug = veiledDirectDebugIrradiance;
#elif VEILED_RENDER_DEBUG == 24
    vec3 secondaryDebug = veiledSecondaryDebugRadiance;
#elif VEILED_RENDER_DEBUG == 26
    uint directDebugFlags = veiledDirectReceiverFlags;
#elif VEILED_RENDER_DEBUG == 32
    uint directWorkLimit = veiledDirectWorkLimit;
#elif VEILED_RENDER_DEBUG == 35 && defined(VEILED_ACTOR_BLOCKERS)
    vec2 actorTerrainOnly = vec2(veiledActorShadowSamples.gb) / float(max(1u, veiledActorShadowSamples.r));
#elif VEILED_RENDER_DEBUG == 36
    vec3 wideLightingDiagnostic = veiledWideLightingDiagnostic;
#endif
#else
    localDiffuse = veiledSurfaceBlockLight(lightLevels, playerPosition, normalWorld, volume);
#endif
#if defined(VEILED_BLOCK_SHADOWS_ACTIVE) && defined(HAS_SURFACE_NORMAL)
    uint analyticHands = lanternReplacementWeight > 0.0 ? veiledAnalyticLanternHands() : 0u;
    vec3 heldDirect = deferLocal ? vec3(0.0) : heldIrradiance(viewPosition, lanternReplacementWeight, analyticHands);
#else
    vec3 heldDirect = heldIrradiance(viewPosition);
#endif
    vec3 sky = skyIrradiance();
    vec3 skyLight = sky * materialAo;
    vec3 skyDirect = vec3(0.0);
    vec3 visibility = vec3(1.0);
    vec3 celestialIrradiance = vec3(0.0);
    bool gradientValid = true;
    vec3 biasDebug = vec3(0.0);

#if defined(HAS_SURFACE_NORMAL) && defined(DIRECTIONAL_LIGHTING)
    bool receiver = hasNormal;
#ifdef ENTITY
    receiver = receiver && receivesCelestialEntityLight(entityId);
#endif

    if (receiver) {
        vec3 activeLightView, primary, secondary;
        skyLight = veiledDirectionalSky(normalize(viewNormal), sky, materialAo, activeLightView, primary, secondary);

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

        skyDirect = secondary + primary * visibility;
        celestialIrradiance = skyAccess * primary * visibility;
        contactDirect = albedo * celestialIrradiance;
    }
#endif

    radiance *= veiledSurfaceIrradianceOverPi(lightLevels, materialAo, skyLight + skyDirect, localDiffuse) + heldDirect;
#ifdef VEILED_ACTOR_AMBIENT_RECEIVER
    contactAmbient = albedo * veiledSurfaceIrradianceOverPi(lightLevels, materialAo, skyLight, localIndirect);
#endif
#if VEILED_RENDER_DEBUG == 30
    vec3 reflectedRadiance = vec3(0.0);
#endif
#if VEILED_RENDER_DEBUG == 31 && defined(VEILED_SAMPLE_WATER_REFRACTION)
    uint transmissionStatus = VEILED_WATER_TRANSMISSION_INACTIVE;
#endif
#ifdef VEILED_SURFACE_RECEIVER
    if (hasSurfaceMaterial && hasNormal && isEyeInWater <= 1) {
        VeiledReceiverTerms terms = veiledReceiverTerms(physical, shadingNormal, -incident,
            visibility, skyAccess, localSpecular);
        vec3 retainedDiffuse = terms.diffuseMultiplier;
        radiance = radiance * retainedDiffuse + terms.emission + terms.directSpecular;
#ifdef VEILED_REFLECTION_RECEIVER
#ifdef COLOR_ONLY
        const bool transparent = true;
#else
        const bool transparent = false;
#endif
        bool water = transparent && veiledWaterInterface(surfaceMaterial);
        float angularFootprint = max(length(positionDx), length(positionDy)) / max(length(viewPosition), 0.001);
        VeiledDielectricInterface optics = VeiledDielectricInterface(vec3(0.0), vec3(0.0), 0.0, 1.0, false);
        if (water) optics = veiledWaterOptics(incident, normalWorld, shadingNormal);
        WaterTransmission transmission = WaterTransmission(vec3(0.0),
            optics.totalInternalReflection ? VEILED_WATER_TRANSMISSION_INACTIVE : VEILED_WATER_TRANSMISSION_DISABLED, 0u, 0.0);
#ifdef VEILED_SAMPLE_WATER_REFRACTION
        if (veiledForwardPass != 0 && water) {
            transmission = veiledWaterTransmission(viewPosition, playerPosition, normalWorld, incident,
                surfaceMaterial, optics, angularFootprint);
#if VEILED_RENDER_DEBUG == 31
            transmissionStatus = transmission.status;
#endif
        }
#endif
#if defined(VEILED_REFLECTION_DENOISE_ACTIVE) && defined(OPAQUE_CONTACT_RECEIVER) && VEILED_RENDER_DEBUG == 0
        reconstructReflection = !water && veiledOpticalHistoryTargetsReady && taaActiveView() && isEyeInWater == 0;
#endif
        float strength, roughness;
        VeiledReflection reflection;
        reflectiveReceiver = veiledReceiverReflection(surfaceMaterial, physical, uv, materialLod,
            playerPosition, normalWorld, shadingNormal, incident, water, optics, reconstructReflection,
            lanternReplacementWeight, angularFootprint, water ? 0u : terms.analyticalEmitters, strength, roughness, reflection);
        reflectionStatus = reflection.status;
        bool complete = reflectiveReceiver && veiledReflectionComplete(reflectionStatus);
        vec3 contribution = complete ? reflection.knownRadiance : vec3(0.0);
        reflectionTerminal = complete && reflection.terminalApproximation;
        if (complete && reflection.planarHistoryValid) {
            reflectionVirtualPoint = reflection.virtualPoint;
            reflectionPlanarKey = reflection.planarPathKey;
        }
#ifdef VEILED_REFLECTION_DENOISE_ACTIVE
        if (reconstructReflection && complete) {
            uint flags = veiledReflectionFlags(reflection, roughness);
            if ((flags & (VEILED_REFLECTION_ENVIRONMENT | VEILED_REFLECTION_HISTORY_ELIGIBLE))
                    == (VEILED_REFLECTION_ENVIRONMENT | VEILED_REFLECTION_HISTORY_ELIGIBLE)) {
                uint guideBits = (uint(surfaceMaterial) & VEILED_SCENE_ID_MASK) | VEILED_REFLECTION_GUIDE_ENVIRONMENT;
                reflectionGuide = vec4(float(guideBits), roughness, angularFootprint, 0.0);
                reflectionPath = vec4(0.0, float(reflection.exteriorRevision),
                    encodeOctNormal(normalize(reflect(incident, shadingNormal))));
                veiledEncodeDependencies(reflection.dependencies, veiledReflectionActorJournal(), reflectionGuide, reflectionPath);
                if (reflectionGuide.w < 0.0) flags &= ~VEILED_REFLECTION_HISTORY_ELIGIBLE;
            } else if ((flags & (VEILED_REFLECTION_HISTORY_ELIGIBLE | VEILED_REFLECTION_SPATIAL_ELIGIBLE)) != 0u) {
                uint mode = reflection.planarHistoryValid ? VEILED_REFLECTION_GUIDE_PLANAR : VEILED_REFLECTION_GUIDE_ROUGH;
                uint guideBits = uint(surfaceMaterial) & VEILED_SCENE_ID_MASK;
                guideBits |= mode | (reflection.hasFirstHit ? VEILED_REFLECTION_GUIDE_HAS_HIT : 0u);
                bool actorTranslation = reflection.translatedActorPath != 0u;
                guideBits |= reflection.actorGuideFlags;
                float distance = reflection.hasFirstHit ? length(reflection.firstHit - playerPosition) : 0.0;
                reflectionGuide = vec4(float(guideBits), reflection.planarHistoryValid ? 0.0 : roughness,
                    reflection.planarHistoryValid ? dot(normalWorld, playerPosition) : distance, 0.0);
                reflectionPath = reflection.planarHistoryValid
                    ? vec4(reflection.virtualPoint, float(actorTranslation ? reflection.translatedActorPath : reflection.planarPathKey))
                    : vec4(0.0, float(reflection.firstSurfaceKey), 0.0, 0.0);
                veiledEncodeDependencies(reflection.dependencies, veiledReflectionActorJournal(), reflectionGuide, reflectionPath);
            }
            rawReflection = vec4(contribution, float(flags));
            contribution = vec3(0.0);
        }
#endif
        if (water) {
            vec4 composed = veiledComposeWater(radiance, surface.a, optics.reflectance, transmission, contribution);
            radiance = composed.rgb;
            surface.a = composed.a;
            reflectiveReceiver = true;
        } else if (complete || (reflectiveReceiver && reconstructReflection)) {
            if (physical.kind != 0) {
                radiance += contribution;
            } else if (transparent) {
                float coverage = surface.a * (1.0 - strength);
                surface.a = coverage + strength;
                radiance = surface.a > 0.0 ? (radiance * coverage + contribution) / surface.a : vec3(0.0);
            } else {
                retainedDiffuse = vec3(1.0 - strength);
                radiance = radiance * retainedDiffuse + contribution;
            }
        }
#if VEILED_RENDER_DEBUG == 30
        reflectedRadiance = contribution;
#endif
#endif
        contactDirect *= retainedDiffuse;
#ifdef VEILED_ACTOR_AMBIENT_RECEIVER
        contactAmbient *= retainedDiffuse;
#endif
    }
#endif
    vec3 emission = vec3(0.0);
#if defined(EMISSIVE_BLOCKS) && (defined(TERRAIN) || defined(VEILED_ITEM_SURFACE))
    if (surfaceMaterial != 0) emission = veiledSurfaceEmission(albedo, materialGlow(materialRecord(surfaceMaterial)));
#endif
    radiance += emission;
#ifndef VEILED_LAYERED_ATMOSPHERE_ACTIVE
    if (isEyeInWater == 1) {
        VeiledPrimaryWater water = veiledPrimaryWater(viewPosition);
        radiance = applyAtmosphere(water.transfer, radiance);
    } else if (isImmersed()) {
        radiance = mix(toLinear(fogColor), radiance, immersionTransmittance(viewPosition));
    }
#endif
#if VEILED_RENDER_DEBUG == 1
    float visible = luminance(visibility);
    radiance = vec3(visible, visible, gradientValid ? visible : 0.0);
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
#elif VEILED_RENDER_DEBUG == 21
    radiance = emission;
#elif VEILED_RENDER_DEBUG == 22
    radiance = celestialIrradiance;
#elif VEILED_RENDER_DEBUG == 23
#if defined(VEILED_BLOCK_SHADOWS_ACTIVE) && defined(HAS_SURFACE_NORMAL)
    radiance = directDebug;
#else
    radiance = vec3(0.0);
#endif
#elif VEILED_RENDER_DEBUG == 24
#if defined(VEILED_SECONDARY_LIGHT_ACTIVE) && defined(HAS_SURFACE_NORMAL)
    radiance = secondaryDebug;
#else
    radiance = vec3(0.0);
#endif
#elif VEILED_RENDER_DEBUG == 25
    radiance = vec3(0.0);
    if (reflectionTerminal) radiance = vec3(0.12, 0.8, 0.2);
    else if (reflectionStatus == VEILED_TRACE_ENVIRONMENT_ESCAPE) radiance = vec3(0.1, 0.5, 1.0);
    else if (reflectionStatus == VEILED_TRACE_BUDGET) radiance = vec3(1.0, 0.4, 0.0);
    else if (reflectionStatus == VEILED_TRACE_UNKNOWN) radiance = vec3(1.0, 0.0, 0.6);
    else if (reflectionStatus == VEILED_TRACE_HIT) radiance = vec3(0.6);
#elif VEILED_RENDER_DEBUG == 26
    radiance = vec3(0.0);
#if defined(VEILED_BLOCK_SHADOWS_ACTIVE) && defined(HAS_SURFACE_NORMAL)
    uint flags = directDebugFlags;
    if (flags == 0u) radiance = vec3(0.12, 0.8, 0.2);
    else if ((flags & VEILED_DIRECT_DIFFUSE_BOUNDED_FLAG) != 0u) radiance = vec3(0.1, 0.8, 0.8);
    else if ((flags & directGenerationMismatch) != 0u) radiance = vec3(1.0, 0.0, 1.0);
    else if ((flags & directActorUnavailable) != 0u) radiance = vec3(0.2, 0.1, 1.0);
    else if ((flags & directWorkExhausted) != 0u) radiance = vec3(1.0, 0.4, 0.0);
    else if ((flags & directMissingBaseline) != 0u) radiance = vec3(0.1, 0.6, 1.0);
    else if ((flags & directUnsupportedEmitter) != 0u) radiance = vec3(0.9, 0.8, 0.1);
    else radiance = vec3(1.0, 0.0, 0.0);
#endif
#elif VEILED_RENDER_DEBUG == 32
    radiance = vec3(0.0);
#if defined(VEILED_BLOCK_SHADOWS_ACTIVE) && defined(HAS_SURFACE_NORMAL)
    radiance = vec3(equal(uvec3(directWorkLimit), uvec3(directLimitSources, directLimitTerrain, directLimitActors)));
#endif
#elif VEILED_RENDER_DEBUG == 33
    radiance = vec3(0.0);
#ifdef VEILED_SURFACE_RECEIVER
    if (materialStatus == VEILED_RECEIVER_MATERIAL_VALID) radiance = vec3(0.12, 0.8, 0.2);
    else if (materialStatus == VEILED_RECEIVER_MAP_UNAVAILABLE) radiance = vec3(1.0, 0.0, 0.6);
#endif
#elif VEILED_RENDER_DEBUG == 35
    radiance = vec3(0.0);
#if defined(VEILED_BLOCK_SHADOWS_ACTIVE) && defined(HAS_SURFACE_NORMAL) && defined(VEILED_ACTOR_BLOCKERS)
    radiance = vec3(actorTerrainOnly.x, 0.0, actorTerrainOnly.y);
#endif
#elif VEILED_RENDER_DEBUG == 36
    radiance = vec3(0.0);
#if defined(VEILED_BLOCK_SHADOWS_ACTIVE) && defined(HAS_SURFACE_NORMAL)
    radiance = wideLightingDiagnostic;
#endif
#elif VEILED_RENDER_DEBUG == 29
    radiance = vec3(0.0);
#if defined(VEILED_SECONDARY_LIGHT_ACTIVE) && defined(HAS_SURFACE_NORMAL)
    if (currentSecondaryDescriptorValid()) {
        uint flags = currentSecondary(directFlags);
        if (currentSecondary(directIntervalPublished) != 0u) radiance = vec3(0.8, 0.55, 0.1);
        else if (currentSecondary(secondaryPendingSeeds) != 0u) radiance = vec3(0.1, 0.6, 1.0);
        else if (flags == 0u) radiance = vec3(0.12, 0.8, 0.2);
        else if ((flags & directPrecisionLimited) != 0u) radiance = vec3(1.0, 0.0, 0.6);
        else if ((flags & directUnconverged) != 0u) radiance = vec3(1.0, 0.4, 0.0);
        else radiance = vec3(1.0, 0.0, 0.0);
    }
#endif
#elif VEILED_RENDER_DEBUG == 30
    radiance = reflectedRadiance;
#elif VEILED_RENDER_DEBUG == 31
    radiance = vec3(0.0);
#ifdef VEILED_SAMPLE_WATER_REFRACTION
    if (transmissionStatus == VEILED_WATER_TRANSMISSION_HIT) radiance = vec3(0.12, 0.8, 0.2);
    else if (transmissionStatus == VEILED_WATER_TRANSMISSION_ENVIRONMENT) radiance = vec3(0.05, 0.85, 0.95);
    else if (transmissionStatus == VEILED_WATER_TRANSMISSION_BUDGET) radiance = vec3(1.0, 0.4, 0.0);
    else if (transmissionStatus == VEILED_WATER_TRANSMISSION_UNKNOWN) radiance = vec3(1.0, 0.0, 0.6);
    else if (transmissionStatus == VEILED_WATER_TRANSMISSION_NO_SCREEN_HIT) radiance = vec3(0.1, 0.5, 1.0);
#endif
#elif VEILED_RENDER_DEBUG == 6 && defined(VEILED_LPV_ACTIVE)
    ivec3 cell = ivec3(floor(lpvPosition(playerPosition)));
    radiance = vec3(0.0);
    if (lpvInside(cell) && lpvMatches(sampledLpvState(0), sampledLpvState(1), frameCounter)) {
        uint word = sampledMaterial(cell);
        radiance = vec3(float(materialFaces(word)) / 63.0,
            luminance(materialEmission(word)), sampledLpvLight(cell).a / lpvTintFadeSeconds);
    }
#endif
#endif

    vec4 metadata = vec4(0.0);
    vec4 direct = vec4(0.0);
    vec4 motion = vec4(0.0);
    float reactive = 1.0;
#if defined(VEILED_HAND) && defined(METADATA_OUTPUT)
    metadata = vec4(viewPosition, -1.0);
#ifdef VEILED_TAA_ACTIVE
    if (veiledHandGuidance && hasNormal && surface.a >= 1.0) {
        metadata.w = encodeHandNormal(normalize(viewNormal));
        reactive = 0.0;
    }
#endif
#endif
#ifdef SKY
    reactive = 0.0;
#endif
#if defined(VEILED_SURFACE_GUIDE) && defined(OPAQUE_CONTACT_RECEIVER) && defined(HAS_SURFACE_NORMAL)
    if (hasNormal) {
        metadata = vec4(encodeOctNormal(normalWorld), gl_FragCoord.z, 1.0);
        direct = vec4(contactDirect, celestialContactContribution);
        reactive = 0.0;
    }
#endif
#if defined(VEILED_TEMPORAL_MOTION_ACTIVE) && defined(ENTITY) && !defined(VEILED_FORWARD_ALPHA) && !defined(VEILED_FORWARD_ADDITIVE)
    if (actorTemporalPolicy(actorOwner) && hasNormal && surface.a >= 1.0 && !reflectiveReceiver) {
        metadata = vec4(encodeOctNormal(normalWorld), gl_FragCoord.z, actorOwner);
        reactive = 0.0;
        if (actorPreviousClip.w > 0.0 && actorPreviousDepth > 0.0 && dot(actorPreviousNormal, actorPreviousNormal) > 1e-8) {
            motion = vec4(actorPreviousClip.xy / actorPreviousClip.w * 0.5 + 0.5, actorPreviousDepth,
                packActorNormal(normalize(actorPreviousNormal)));
        }
    }
#endif
#ifdef VEILED_ACTOR_AMBIENT_RECEIVER
    if (hasNormal && surface.a >= 1.0 && receivesCelestialEntityLight(entityId)) {
        metadata.xyz = vec3(encodeOctNormal(normalWorld), gl_FragCoord.z);
        direct = vec4(contactAmbient, actorAmbientContribution);
    }
#endif
    if (reflectiveReceiver && !reconstructReflection) {
#if defined(VEILED_TEMPORAL_MOTION_ACTIVE) && defined(VEILED_REFLECTION_RECEIVER)
        if (metadata.w == staticSurfacePolicy && reflectionPlanarKey != 0u) {
            metadata.w = float(reflectionPlanarKey);
            motion = vec4(reflectionVirtualPoint, dot(normalWorld, playerPosition));
        } else
#endif
            reactive = 1.0;
    }
#ifdef VEILED_ACTOR_BLOCKERS
    if (veiledActorShadowReactive) reactive = 1.0;
#endif
#if defined(VEILED_FORWARD_ATMOSPHERE) && !defined(VEILED_SURFACE_DEBUG) && !defined(VEILED_LIGHTING_DEBUG) && VEILED_RENDER_DEBUG != 10
    if (veiledForwardPass != 0) {
#if VEILED_RENDER_DEBUG == 28
        float distance = forwardAtmosphereEndpoint(viewPosition, gl_FragCoord.xy).distanceAlongRay;
        radiance = vec3(0.0, clamp(log2(1.0 + distance) / 8.0, 0.0, 1.0), 1.0);
#else
        FogResult transfer = forwardAtmosphere(viewPosition, gl_FragCoord.xy);
#ifdef VEILED_FORWARD_ALPHA
        radiance = applyAtmosphere(transfer, radiance);
        direct = vec4(transfer.signedShaft, 0.0, 0.0, surface.a);
#else
        radiance *= transfer.transmittance;
#endif
#endif
    }
#endif
    writeGeometryOutputs(vec4(radiance, surface.a), direct, metadata, reactive, motion,
        rawReflection, reflectionGuide, reflectionPath, localAlbedo, localReceiver);
}
