#define DIRECT_STATUS_WRITE
#define DIRECT_STATUS_PUBLISH
#include "/lib/lighting/local_history_descriptor.glsl"
#include "/lib/lpv/direct_publication.glsl"
#ifdef VEILED_ACTOR_SHADOWS_ACTIVE
#include "/lib/scene/actor_dependencies.glsl"
#endif

layout(local_size_x = 1, local_size_y = 1, local_size_z = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);
uniform sampler2D colortex25;
uniform sampler2D colortex27;
uniform sampler2D colortex28;

void main() {
    if (!veiledTaaView || !veiledOpticalHistoryTargetsReady) return;
    int row = veiledLocalHistoryRow(frameCounter);
    writeLightingStatus(row, localHistoryFrame, 0xffffffffu);
    if (!veiledLocalHistoryView() || !directScenePublished(frameCounter)) return;

#ifdef VEILED_ACTOR_SHADOWS_ACTIVE
    ReflectionActorJournal journal = veiledReflectionActorJournal();
    if (!journal.complete) return;
#endif
    ivec3 dependencyOrigin = veiledLocalDependencyOrigin();
    ivec2 extent = textureSize(colortex25, 0);
    if (any(notEqual(extent, textureSize(colortex27, 0))) || any(notEqual(extent, textureSize(colortex28, 0)))) return;
    writeLightingStatus(row, localHistoryWorld, uint(veiledLocalHistoryOpticalEpoch));
    writeLightingStatus(row, localHistoryView, uint(veiledLocalHistoryViewEpoch));
    writeLightingStatus(row, localHistoryView + 1, uint(VEILED_EXPECTED_RENDERER_ABI));
    writeLightingStatus(row, localHistoryExtent, uint(extent.x));
    writeLightingStatus(row, localHistoryExtent + 1, uint(extent.y));
    writeLightingStatus(row, localHistoryOpticalRevision, uint(veiledOpticalVisibilityRevision));
    writeLightingStatus(row, localHistoryMaterial, lpvMaterialStamp());
    writeLightingStatus(row, localHistorySamples, uint(DIRECT_LIGHT_SAMPLES));
    writeLightingStatus(row, localHistoryDependencyOrigin, uint(dependencyOrigin.x));
    writeLightingStatus(row, localHistoryDependencyOrigin + 1, uint(dependencyOrigin.y));
    writeLightingStatus(row, localHistoryDependencyOrigin + 2, uint(dependencyOrigin.z));
    writeLightingStatus(row, localHistoryFrame, uint(frameCounter));
}
