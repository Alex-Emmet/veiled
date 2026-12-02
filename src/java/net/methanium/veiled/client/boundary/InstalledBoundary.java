package net.methanium.veiled.client.boundary;

import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.spatial.BoundaryUpdate;

// An accepted update and its compiled geometry become visible together.
public record InstalledBoundary(BoundaryUpdate update, CompiledMovementPlan plan) {}
