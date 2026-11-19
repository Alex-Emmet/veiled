package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.WorldXZ;

interface ProjectionInspectorContext extends InspectorWidgets, InspectorCommands {
    MapPage page();
    long cartographyRevision();
    WorldXZ playerWorld();
    void centerCanvas(MapPoint point);
    void leaveEditorForCalibration();
}
