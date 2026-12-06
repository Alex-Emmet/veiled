#ifndef VEILED_REFLECTION_GUIDE_GLSL
#define VEILED_REFLECTION_GUIDE_GLSL

#include "/lib/reflection/dependencies.glsl"

uint veiledReflectionGuideBits(vec4 guide) {
    float encoded = guide.x;
    if (isnan(encoded) || encoded < 0.0 || encoded > float(VEILED_REFLECTION_GUIDE_MASK)
            || encoded != floor(encoded)) return 0u;
    return uint(encoded);
}

uint veiledReflectionGuideMaterial(vec4 guide) {
    return veiledReflectionGuideBits(guide) & VEILED_SCENE_ID_MASK;
}

bool veiledReflectionGuideHasHit(vec4 guide) {
    return (veiledReflectionGuideBits(guide) & VEILED_REFLECTION_GUIDE_HAS_HIT) != 0u;
}

bool veiledReflectionGuideActorTranslation(vec4 guide) {
    return (veiledReflectionGuideBits(guide) & VEILED_REFLECTION_GUIDE_ACTOR_TRANSLATION) != 0u;
}

uint veiledReflectionActorPath(uint part, uint primitive) {
    return (part - 1u) * VEILED_REFLECTION_ACTOR_PRIMITIVE_STRIDE + primitive + 1u;
}

uint veiledReflectionActorPart(uint path) {
    return (path - 1u) / VEILED_REFLECTION_ACTOR_PRIMITIVE_STRIDE + 1u;
}

uint veiledReflectionActorPrimitive(uint path) {
    return (path - 1u) % VEILED_REFLECTION_ACTOR_PRIMITIVE_STRIDE;
}

uint veiledReflectionGuideMode(vec4 guide) {
    uint mode = veiledReflectionGuideBits(guide) & VEILED_REFLECTION_GUIDE_MODE_MASK;
    if (mode == VEILED_REFLECTION_GUIDE_PLANAR && veiledReflectionGuideHasHit(guide)) return mode;
    return mode == VEILED_REFLECTION_GUIDE_ROUGH ? mode : 0u;
}

float veiledPackDependencyCell(uvec3 cell) {
    return float(cell.x | (cell.y << VEILED_REFLECTION_DEPENDENCY_AXIS_BITS)
        | (cell.z << (2u * VEILED_REFLECTION_DEPENDENCY_AXIS_BITS)));
}

ivec3 veiledUnpackDependencyCell(float encoded) {
    uint bits = uint(encoded);
    return ivec3(uvec3(bits, bits >> VEILED_REFLECTION_DEPENDENCY_AXIS_BITS,
        bits >> (2u * VEILED_REFLECTION_DEPENDENCY_AXIS_BITS)) & VEILED_REFLECTION_DEPENDENCY_AXIS_MASK);
}

bool veiledValidDependencyCell(float encoded) {
    return !isnan(encoded) && encoded >= 0.0 && encoded <= float(VEILED_REFLECTION_DEPENDENCY_MASK)
        && encoded == floor(encoded);
}

ReflectionDependencies veiledDecodeDependencies(vec4 guide, vec4 path, ReflectionActorJournal journal) {
    uint mode = veiledReflectionGuideMode(guide);
    float upper = mode == VEILED_REFLECTION_GUIDE_PLANAR ? guide.y : path.x;
    if (!journal.complete || mode == 0u || !veiledValidDependencyCell(guide.w)
            || !veiledValidDependencyCell(upper)) return veiledIncompleteDependencies();
    ivec3 minimumCell = veiledUnpackDependencyCell(guide.w) + journal.origin;
    ivec3 maximumCell = veiledUnpackDependencyCell(upper) + journal.origin;
    return ReflectionDependencies(minimumCell, maximumCell, all(lessThanEqual(minimumCell, maximumCell)));
}

void veiledEncodeDependencies(ReflectionDependencies region, ReflectionActorJournal journal,
        inout vec4 guide, inout vec4 path) {
    guide.w = -1.0;
    if (!journal.complete || !region.complete) return;
    ivec3 lower = region.minimumCell - journal.origin;
    ivec3 upper = region.maximumCell - journal.origin;
    if (any(lessThan(lower, ivec3(0))) || any(greaterThan(upper, ivec3(VEILED_REFLECTION_DEPENDENCY_AXIS_MASK)))
            || any(greaterThan(lower, upper))) return;
    guide.w = veiledPackDependencyCell(uvec3(lower));
    float upperCell = veiledPackDependencyCell(uvec3(upper));
    if (veiledReflectionGuideMode(guide) == VEILED_REFLECTION_GUIDE_PLANAR) {
        guide.y = upperCell;
    } else {
        path.x = upperCell;
    }
}

#endif
