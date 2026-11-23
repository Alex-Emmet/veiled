package net.methanium.veiled.infrastructure.navigation.page;

import net.methanium.veiled.map.model.position.PositionRegion;

public interface NavigationGraphAccess {
    NavigationArtifactIdentity identity();
    NavigationPageLookup acquire(NavigationPageId page);
    default NavigationGoalCursor goalsIn(PositionRegion target) { return new NavigationGoalCursor(target); }
}
