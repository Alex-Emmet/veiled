package net.methanium.veiled.acoustic;

import net.methanium.veiled.map.PlayArea;
import net.methanium.veiled.map.VerticalPlayBounds;

public record GeometryRevision(PlayArea area, VerticalPlayBounds bounds, long worldRevision) {}
