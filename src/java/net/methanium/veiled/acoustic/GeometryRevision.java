package net.methanium.veiled.acoustic;

import net.methanium.veiled.map.CircularPlayArea;
import net.methanium.veiled.map.VerticalPlayBounds;

public record GeometryRevision(CircularPlayArea area, VerticalPlayBounds bounds, long worldRevision) {}
