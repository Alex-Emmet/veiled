#ifndef VEILED_ACTOR_DEPENDENCIES_GLSL
#define VEILED_ACTOR_DEPENDENCIES_GLSL

#include "/lib/atmosphere.glsl"
#include "/lib/scene/actor_texture.glsl"

struct ReflectionDependencies {
    ivec3 minimumCell;
    ivec3 maximumCell;
    bool complete;
};

struct ReflectionActorJournal {
    ivec3 origin;
    uint sequence;
    uint oldest;
    uint count;
    bool complete;
};

uniform bool veiledActorJournalUnavailable;

ReflectionDependencies veiledIncompleteDependencies() {
    return ReflectionDependencies(ivec3(0), ivec3(0), false);
}

ReflectionDependencies veiledUnionDependencies(ReflectionDependencies a, ReflectionDependencies b) {
    return ReflectionDependencies(min(a.minimumCell, b.minimumCell), max(a.maximumCell, b.maximumCell),
        a.complete && b.complete);
}

ReflectionDependencies veiledReflectionRegion(vec3 a, vec3 b, float padding) {
    vec3 lower = min(a, b) + cameraPositionFract - padding;
    vec3 upper = max(a, b) + cameraPositionFract + padding;
    if (any(isnan(lower)) || any(isnan(upper)) || any(lessThan(lower, vec3(-1024.0)))
            || any(greaterThan(upper, vec3(1024.0)))
            || any(lessThan(cameraPositionInt, ivec3(-int(VEILED_REFLECTION_WORLD_CELL_LIMIT))))
            || any(greaterThan(cameraPositionInt, ivec3(VEILED_REFLECTION_WORLD_CELL_LIMIT)))) {
        return veiledIncompleteDependencies();
    }

    // Include both cells at integer boundaries and cover FP32 ray endpoint rounding.
    return ReflectionDependencies(cameraPositionInt + ivec3(floor(lower - 0.001)),
        cameraPositionInt + ivec3(ceil(upper + 0.001)), true);
}

ReflectionActorJournal veiledReflectionActorJournal() {
    ReflectionActorJournal journal = ReflectionActorJournal(ivec3(0), 0u, 0u, 0u, false);
    if (veiledActorJournalUnavailable || !veiledActorTextureMatches()) return journal;
    int column = int(VEILED_SCENE_ACTOR_INDEX_COLUMN);
    int row = int(VEILED_SCENE_ACTOR_JOURNAL_START);
    uvec4 header = veiledActorTexel(column, row);
    uvec4 metadata = veiledActorTexel(column + 1, row);
    ivec3 origin = ivec3(header.xyz);
    int limit = int(VEILED_REFLECTION_WORLD_CELL_LIMIT);
    if (metadata.z != 1u || metadata.w != uint(VEILED_EXPECTED_RENDERER_ABI) || metadata.x > header.w || header.w == 0u
            || header.w > VEILED_REFLECTION_EXACT_INTEGER || metadata.y > VEILED_SCENE_ACTOR_JOURNAL_CAPACITY
            || any(lessThan(origin, ivec3(-limit))) || any(greaterThan(origin, ivec3(limit)))) return journal;
    if (any(lessThan(cameraPositionInt, origin))
            || any(greaterThan(cameraPositionInt, origin + ivec3(VEILED_REFLECTION_DEPENDENCY_AXIS_MASK)))) return journal;
    return ReflectionActorJournal(origin, header.w, metadata.x, metadata.y, true);
}

bool veiledActorDependenciesUnchanged(ReflectionActorJournal journal, float encoded, ReflectionDependencies region,
        uint translatedActor) {
    if (!journal.complete || !region.complete || isnan(encoded)
            || encoded < float(journal.oldest) || encoded > float(journal.sequence) || encoded != floor(encoded)) return false;
    uint previous = uint(encoded);
    if (translatedActor != 0u && journal.sequence != previous + 1u) return false;
    if (previous == journal.sequence) return true;

    int column = int(VEILED_SCENE_ACTOR_INDEX_COLUMN);
    uint newest = journal.sequence;
    for (uint visited = 0u; visited < journal.count; visited++) {
        if (visited >= VEILED_SCENE_ACTOR_JOURNAL_WORK) return false;
        int row = int(VEILED_SCENE_ACTOR_JOURNAL_START + journal.count - visited);
        uvec4 a = veiledActorTexel(column, row);
        uvec4 b = veiledActorTexel(column + 1, row);
        ivec3 lower = ivec3(a.xyz), upper = ivec3(b.xyz);
        if (a.w < journal.oldest || a.w > newest || any(greaterThan(lower, upper))) return false;
        if (a.w <= previous) return true;
        if ((translatedActor == 0u || b.w != translatedActor)
                && all(lessThanEqual(lower, region.maximumCell)) && all(lessThanEqual(region.minimumCell, upper))) return false;
        newest = a.w;
    }
    return true;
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

#endif
