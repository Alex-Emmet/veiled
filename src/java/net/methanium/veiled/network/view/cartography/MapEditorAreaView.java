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


public record MapEditorAreaView(net.methanium.veiled.map.model.geometry.PlayArea shape) {
    public MapEditorAreaView(double centerX, double centerZ, double radius) {
        this(new net.methanium.veiled.map.model.geometry.CircularPlayArea(centerX, centerZ, radius));
    }
    public double centerX() { return shape.centerX(); }
    public double centerZ() { return shape.centerZ(); }
    public double radius() { return shape.radius(); }
}
