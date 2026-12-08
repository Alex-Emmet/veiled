#ifndef VEILED_LPV_DIRECT_STATUS_GLSL
#define VEILED_LPV_DIRECT_STATUS_GLSL

#include "/lib/lpv/resources.glsl"
#include "/lib/lpv/coordinates.glsl"

uniform usampler3D veiledOpticalBaselineTex;
uniform usampler3D veiledOpticalValidityTex;
uniform bool veiledOpticalSceneReady;
uniform bool veiledOpticalAnimatedAtlas;
uniform ivec3 veiledOpticalSceneAnchor;
uniform vec2 veiledOpticalWorldHeight;
uniform int veiledOpticalHistoryGeneration;
uniform ivec3 veiledDirtySeedMin;
uniform ivec3 veiledDirtySeedMax;

const int directFlags = 0;
const int directSeedMaximum = 1;
const int directResidualMaximum = 2;
const int secondaryPendingSeeds = 3;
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
// Upper bound only: it may count a replaced proxy and its analytic lantern.
const int directPossibleEmitterCount = 21;
const int directIntervalPublished = 22;
const int secondaryEnvironmentDependencies = int(VEILED_LPV_SECONDARY_ENVIRONMENT_FIELD);

const uint secondaryEnvironmentUnknown = 1u;
const uint secondaryEnvironmentSky = 2u;
const uint secondaryEnvironmentCelestial = 4u;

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
    int size = textureSize(veiledOpticalBaselineTex, 0).x;
    ivec3 world = cell + cameraPositionInt - lpvSize / 2;
    return lpvWrappedWorldCell(world, size);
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

#ifdef VEILED_WIDE_LOCAL_LIGHTS_ACTIVE
bool wideOpticalCellKnown(ivec3 cell) {
    const int extra = int(VEILED_WIDE_LOCAL_CAPTURE_EXTRA) / 2;
    return all(greaterThanEqual(cell, ivec3(-extra))) && all(lessThan(cell, lpvSize + extra))
        && (opticalSceneCell(cell) & VEILED_SCENE_PRESENT) != 0u;
}
#endif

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

void flagDirectStatus(uint flags) {
    imageAtomicOr(veiledDirectStatus, ivec2(directFlags, int(VEILED_LPV_SECONDARY_WORK_ROW)), flags);
}
#endif

#ifdef DIRECT_STATUS_WRITE
uint readLightingStatus(int row, int field) {
    return imageLoad(veiledDirectStatus, ivec2(field, row)).r;
}

#ifdef DIRECT_STATUS_PUBLISH
void writeLightingStatus(int row, int field, uint value) {
    imageStore(veiledDirectStatus, ivec2(field, row), uvec4(value));
}

void writeDirectStatus(int field, uint value) {
    writeLightingStatus(0, field, value);
}

void writeLightingIdentity(int row, uint generation) {
    writeLightingStatus(row, directWorldLow, uint(veiledRenderEpoch.x));
    writeLightingStatus(row, directWorldHigh, uint(veiledRenderEpoch.y));
    writeLightingStatus(row, directOriginX, uint(cameraPositionInt.x));
    writeLightingStatus(row, directOriginY, uint(cameraPositionInt.y));
    writeLightingStatus(row, directOriginZ, uint(cameraPositionInt.z));
    writeLightingStatus(row, directMaterialStamp, lpvMaterialStamp());
    writeLightingStatus(row, directSceneGeneration, generation);
    writeLightingStatus(row, directFrame, uint(frameCounter));
}
#endif
#else
uniform usampler2D veiledDirectStatusTex;

uint readLightingStatus(int row, int field) {
    return texelFetch(veiledDirectStatusTex, ivec2(field, row), 0).r;
}
#endif

uint readDirectStatus(int field) {
    return readLightingStatus(0, field);
}

bool lightingIdentityMatches(int row, int frame) {
    return frame >= 0 && readLightingStatus(row, directFrame) == uint(frame)
        && readLightingStatus(row, directMaterialStamp) == lpvMaterialStamp()
        && readLightingStatus(row, directWorldLow) == uint(veiledRenderEpoch.x)
        && readLightingStatus(row, directWorldHigh) == uint(veiledRenderEpoch.y);
}

ivec3 lightingPublicationOrigin(int row) {
    return ivec3(readLightingStatus(row, directOriginX),
        readLightingStatus(row, directOriginY), readLightingStatus(row, directOriginZ));
}

#endif
