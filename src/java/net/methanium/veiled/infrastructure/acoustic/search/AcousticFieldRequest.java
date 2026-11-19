package net.methanium.veiled.infrastructure.acoustic.search;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;

public record AcousticFieldRequest(AcousticFieldKey key, AcousticGrid grid, IndexedAcousticTraversal traversal) {}
