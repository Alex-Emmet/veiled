#ifdef VEILED_SECONDARY_LIGHT_ACTIVE
#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/skylight.glsl"
#include "/lib/lpv/direct_status.glsl"
#include "/lib/lpv/secondary_domain.glsl"

uniform bool veiledOpticalAnimatedAtlas;

layout(local_size_x = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);

void main() {
    uint reuse = 0u;
    if (publishedDirectSceneMatches(frameCounter - 1)) {
        reuse |= directReuseSources;
        uvec3 sky = uvec3(readDirectStatus(directSkyRed), readDirectStatus(directSkyGreen),
            readDirectStatus(directSkyBlue));
        if (!veiledOpticalAnimatedAtlas && all(equal(sky, floatBitsToUint(skyIrradiance())))
                && readDirectStatus(directCutoutDependency) == 0u && readDirectStatus(directFlags) == 0u
                && readDirectStatus(directDomainStamp) == secondaryDomainStamp()) {
            reuse |= directReuseSecondary;
        }
    }
    writeDirectStatus(directReuse, reuse);
    if ((reuse & directReuseSources) == 0u) {
        writeDirectStatus(directSourceFlags, 0u);
        writeDirectStatus(directCutoutDependency, 0u);
    }
    if ((reuse & directReuseSecondary) == 0u) {
        writeDirectStatus(directFlags, opticalBaselineDescriptorMatches() ? 0u : directMissingBaseline);
        writeDirectStatus(directSeedMaximum, 0u);
        writeDirectStatus(directResidualMaximum, 0u);
        writeDirectStatus(directStorageDeltaMaximum, 0u);
    }
}
#endif
