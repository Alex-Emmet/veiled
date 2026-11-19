package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;

public record GeometryRevision(PlayArea area, VerticalPlayBounds bounds, long worldRevision) {}
