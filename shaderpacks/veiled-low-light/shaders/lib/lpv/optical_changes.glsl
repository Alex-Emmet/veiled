#ifndef VEILED_LPV_OPTICAL_CHANGES_GLSL
#define VEILED_LPV_OPTICAL_CHANGES_GLSL

#include "/lib/lpv/direct_status.glsl"

// The dirty-seed stream covers radiance changes; the visibility stream excludes surface-colour-only edits.
uniform int veiledDirtySeedSectionCount;
uniform ivec3 veiledDirtySeedSections[8];
uniform ivec3 veiledVisibilityChangeMin;
uniform ivec3 veiledVisibilityChangeMax;
uniform int veiledVisibilityChangeSectionCount;
uniform ivec3 veiledVisibilityChangeSections[8];

bool opticalFootprintKnown(int count, ivec3 changedMin, ivec3 changedMax) {
    return count >= 0 || all(lessThanEqual(changedMin, changedMax));
}

bool opticalBoundsOverlap(ivec3 first, ivec3 last, ivec3 changedFirst, ivec3 changedLast) {
    return all(lessThanEqual(first, changedLast)) && all(lessThanEqual(changedFirst, last));
}

bool opticalFootprintChanged(int count, ivec3 changedMin, ivec3 changedMax, ivec3 sections[8], ivec3 first, ivec3 last) {
    if (count < 0) {
        return !opticalFootprintKnown(count, changedMin, changedMax)
            || opticalBoundsOverlap(first, last, changedMin, changedMax);
    }

    for (int i = 0; i < count; ++i) {
        ivec3 section = sections[i] * int(VEILED_SCENE_TILE_SIZE);
        if (opticalBoundsOverlap(first, last, section, section + int(VEILED_SCENE_TILE_SIZE) - 1)) return true;
    }
    return false;
}

bool opticalChangeFootprintKnown() {
    return opticalFootprintKnown(veiledDirtySeedSectionCount, veiledDirtySeedMin, veiledDirtySeedMax);
}

bool opticalBoundsChanged(ivec3 first, ivec3 last) {
    return opticalFootprintChanged(veiledDirtySeedSectionCount, veiledDirtySeedMin, veiledDirtySeedMax,
        veiledDirtySeedSections, first, last);
}

bool opticalVisibilityFootprintKnown() {
    return opticalFootprintKnown(veiledVisibilityChangeSectionCount, veiledVisibilityChangeMin,
        veiledVisibilityChangeMax);
}

bool opticalVisibilityBoundsChanged(ivec3 first, ivec3 last) {
    return opticalFootprintChanged(veiledVisibilityChangeSectionCount, veiledVisibilityChangeMin,
        veiledVisibilityChangeMax, veiledVisibilityChangeSections, first, last);
}

#endif
