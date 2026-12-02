package net.methanium.veiled.network.view.cartography;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


public record MapEditorRegionView(double x, double y, double z, double radius, float yaw, float pitch, double verticalTolerance,
        java.util.UUID objectId) {
    public MapEditorRegionView(double x, double y, double z, double radius, float yaw, float pitch, double verticalTolerance) {
        this(x, y, z, radius, yaw, pitch, verticalTolerance, null);
    }

    public MapEditorRegionView(double x, double y, double z, double radius) {
        this(x, y, z, radius, 0, 0, 2.0);
    }
    public MapEditorRegionView(double x, double y, double z, double radius, float yaw, float pitch) {
        this(x, y, z, radius, yaw, pitch, 2.0);
    }
}
