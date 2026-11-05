package net.methanium.veiled.client.screen;

import net.methanium.veiled.map.cartography.MapPage;
import net.methanium.veiled.map.cartography.MapPoint;
import net.methanium.veiled.map.cartography.WorldXZ;

interface ProjectionInspectorContext extends InspectorWidgets, InspectorCommands {
    MapPage page();
    long cartographyRevision();
    WorldXZ playerWorld();
    void centerCanvas(MapPoint point);
    void leaveEditorForCalibration();
}
