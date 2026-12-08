#ifndef VEILED_LPV_DIRECT_STATUS_GLSL
#define VEILED_LPV_DIRECT_STATUS_GLSL

#include "/lib/lpv/resources.glsl"
#include "/lib/lpv/coordinates.glsl"

uniform usampler3D veiledOpticalBaselineTex;
uniform usampler3D veiledOpticalValidityTex;
uniform bool veiledOpticalSceneReady;
uniform ivec3 veiledOpticalSceneAnchor;
uniform vec2 veiledOpticalWorldHeight;
uniform int veiledOpticalHistoryGeneration;
uniform ivec3 veiledDirtySeedMin;
uniform ivec3 veiledDirtySeedMax;

const int directFlags = 0;
const int directSeedMaximum = 1;
const int directResidualMaximum = 2;
const int directStreak = 3;
const int directFrame = 4;
const int directWorldLow = 5;
const int directWorldHigh = 6;
const int directOriginX = 7;
const int directOriginY = 8;
const int directOriginZ = 9;
const int directMaterialStamp = 10;
const int directSourceFlags = 11;
const int directIterateReusable = 12;
const int directStorageDeltaMaximum = 13;
const int directSceneGeneration = 14;
const int directDomainStamp = 15;
const int directReuse = 16;
const int directCutoutDependency = 17;
const int directSkyRed = 18;
const int directSkyGreen = 19;
const int directSkyBlue = 20;
const int directPossibleEmitterCount = 21;
const int directIntervalPublished = 22;
const int directPreviousCertificate = 23;
const int directLowerViolation = int(VEILED_LPV_DIRECT_LOWER_VIOLATION);
const int directUpperViolation = int(VEILED_LPV_DIRECT_UPPER_VIOLATION);
const int directLowerInflation = int(VEILED_LPV_DIRECT_LOWER_INFLATION);
const int directUpperInflation = int(VEILED_LPV_DIRECT_UPPER_INFLATION);
const int directEnclosureFailure = int(VEILED_LPV_DIRECT_ENCLOSURE_FAILURE);
const int directResidualFrame = int(VEILED_LPV_DIRECT_RESIDUAL_FRAME);
const int directInflationFrame = int(VEILED_LPV_DIRECT_INFLATION_FRAME);
const int directRepairFrame = int(VEILED_LPV_DIRECT_REPAIR_FRAME);
const int directValidatedFrame = int(VEILED_LPV_DIRECT_VALIDATED_FRAME);
const int directPublishedAbi = int(VEILED_LPV_DIRECT_PUBLISHED_ABI);
const int directSeedFrame = int(VEILED_LPV_DIRECT_SEED_FRAME);
const int directSeedAbi = int(VEILED_LPV_DIRECT_SEED_ABI);
const int directSeedWorldLow = int(VEILED_LPV_DIRECT_SEED_WORLD_LOW);
const int directSeedWorldHigh = int(VEILED_LPV_DIRECT_SEED_WORLD_HIGH);
const int directSeedMaterial = int(VEILED_LPV_DIRECT_SEED_MATERIAL);
const int directSeedScene = int(VEILED_LPV_DIRECT_SEED_SCENE);
const int directSeedOriginX = int(VEILED_LPV_DIRECT_SEED_ORIGIN_X);
const int directSeedOriginY = int(VEILED_LPV_DIRECT_SEED_ORIGIN_Y);
const int directSeedOriginZ = int(VEILED_LPV_DIRECT_SEED_ORIGIN_Z);
const int directSeedDomain = int(VEILED_LPV_DIRECT_SEED_DOMAIN);
const int directPublishedCelestial = int(VEILED_LPV_DIRECT_PUBLISHED_CELESTIAL);

const uint directReuseSources = 1u;
const uint directReuseSecondary = 2u;
const uint directReuseCleanSeeds = 8u;

const uint directMissingBaseline = 1u;
const uint directUnsupportedTopology = 2u;
const uint directUnsupportedEmitter = 4u;
const uint directIncompleteRay = 8u;
const uint directInvalidNumeric = 16u;
const uint directUnconverged = 32u;
const uint directWorkExhausted = 64u;
const uint directPrecisionLimited = 128u;
const uint directActorUnavailable = 256u;
const uint directGenerationMismatch = 512u;
const uint directReadyFrames = 3u;

bool opticalBaselineDescriptorMatches() {
    return veiledHostCompatible() && veiledOpticalSceneReady
        && all(equal(veiledOpticalSceneAnchor, cameraPositionInt));
}

ivec3 opticalTextureCell(ivec3 cell) {
    const int size = LPV_SIZE + int(VEILED_SCENE_TILE_SIZE);
    ivec3 world = cell + cameraPositionInt - lpvSize / 2;
    ivec3 wrapped = world - (world / size) * size;
    return wrapped + ivec3(lessThan(wrapped, ivec3(0))) * size;
}

int opticalOutsideBuildHeight(ivec3 cell) {
    if (veiledOpticalWorldHeight.x >= veiledOpticalWorldHeight.y) return 0;
    float height = float(cell.y + cameraPositionInt.y - LPV_SIZE / 2);
    return int(height > veiledOpticalWorldHeight.y) - int(height < veiledOpticalWorldHeight.x);
}

uint opticalSceneCell(ivec3 cell) {
    int outside = opticalOutsideBuildHeight(cell);
    if (outside != 0) {
        uint sky = outside > 0 ? 15u : 0u;
        return VEILED_SCENE_PRESENT | VEILED_SCENE_EMPTY | (sky << VEILED_SCENE_SKY_LIGHT_SHIFT);
    }
    return texelFetch(veiledOpticalValidityTex, opticalTextureCell(cell), 0).r;
}

bool opticalCellKnown(ivec3 cell) {
    return lpvInside(cell) && (opticalSceneCell(cell) & VEILED_SCENE_PRESENT) != 0u;
}

uint opticalMaterialData(ivec3 cell) {
    if (opticalOutsideBuildHeight(cell) != 0) return 0u;
    return texelFetch(veiledOpticalBaselineTex, opticalTextureCell(cell), 0).r;
}

uint opticalMaterialId(ivec3 cell) {
    return opticalMaterialData(cell) & VEILED_SCENE_ID_MASK;
}

vec3 opticalCellTint(ivec3 cell) {
    uint color = texelFetch(veiledOpticalBaselineTex, opticalTextureCell(cell), 0).g;
    return vec3((uvec3(color) >> uvec3(16u, 8u, 0u)) & 255u) / 255.0;
}

uint opticalMaterialFromData(uint data) {
    uint id = data & VEILED_SCENE_ID_MASK;
    return id == 0u ? 0u : materialWithRuntimeEmission(materialRecord(int(id)), data >> VEILED_SCENE_EMISSION_SHIFT);
}

uint opticalMaterial(ivec3 cell) {
    return opticalMaterialFromData(opticalMaterialData(cell));
}

#ifdef DIRECT_STATUS_WRITE
layout(r32ui) uniform uimage2D veiledDirectStatus;

void rejectSecondaryEnclosure() {
    imageAtomicOr(veiledDirectStatus, ivec2(directEnclosureFailure, 0), 1u);
}

void flagDirectStatus(uint flags) {
    imageAtomicOr(veiledDirectStatus, ivec2(directFlags, 0), flags);
}
#endif

#ifdef DIRECT_SOURCE_VALIDATION
void flagDirectSourceStatus(uint flags) {
    imageAtomicOr(veiledDirectStatus, ivec2(directSourceFlags, 0), flags);
}

void countDirectPossibleEmitter() {
    imageAtomicAdd(veiledDirectStatus, ivec2(directPossibleEmitterCount, 0), 1u);
}

void flagDirectCutoutDependency() {
    imageAtomicOr(veiledDirectStatus, ivec2(directCutoutDependency, 0), 1u);
}
#endif

#ifdef DIRECT_STATUS_WRITE
uint readDirectStatus(int field) {
    return imageLoad(veiledDirectStatus, ivec2(field, 0)).r;
}

#ifdef DIRECT_STATUS_PUBLISH
void writeDirectStatus(int field, uint value) {
    imageStore(veiledDirectStatus, ivec2(field, 0), uvec4(value));
}
#endif
#else
uniform usampler2D veiledDirectStatusTex;

uint readDirectStatus(int field) {
    return texelFetch(veiledDirectStatusTex, ivec2(field, 0), 0).r;
}
#endif

bool directPublicationMatches(int frame) {
    return frame >= 0 && readDirectStatus(directFrame) == uint(frame)
        && readDirectStatus(directPublishedAbi) == uint(veiledRendererAbi)
        && readDirectStatus(directMaterialStamp) == lpvMaterialStamp()
        && readDirectStatus(directWorldLow) == uint(veiledRenderEpoch.x)
        && readDirectStatus(directWorldHigh) == uint(veiledRenderEpoch.y);
}

bool previousDirectPublicationMatches() {
    return veiledInteractiveView && directPublicationMatches(frameCounter - 1);
}

ivec3 directPublicationOrigin() {
    return ivec3(readDirectStatus(directOriginX), readDirectStatus(directOriginY),
        readDirectStatus(directOriginZ));
}

bool publishedDirectSceneMatches(int frame) {
    return opticalBaselineDescriptorMatches() && directPublicationMatches(frame)
        && all(equal(directPublicationOrigin(), cameraPositionInt))
        && readDirectStatus(directSceneGeneration) == uint(veiledOpticalHistoryGeneration);
}

#endif
