package net.methanium.veiled.client.screen;

import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.map.cartography.CartographyDefinition;
import net.methanium.veiled.map.cartography.MapPage;
import net.methanium.veiled.map.cartography.WorldXZ;

interface RegionInspectorContext extends InspectorWidgets, InspectorCommands {
    MapPage page();
    CartographyDefinition definition();
    long cartographyRevision();
    WorldXZ playerWorld();
    double playerY();
    int playerBlockY();
    boolean arrivalSelecting();
    boolean capturePending();
    boolean captureSubmissionPending();
    String capturedRegionName();
    int capturedRegionPriority();
    void captureSecondCorner();
    void beginCapture(String regionId, int priority, String name);
    void leaveEditor();
    void cancelCapture();
}
