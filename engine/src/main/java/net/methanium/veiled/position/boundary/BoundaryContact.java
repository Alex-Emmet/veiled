package net.methanium.veiled.position.boundary;

// The normal points into the direction blocked by this volume.
public record BoundaryContact(String volumeId, BoundaryVector normal) {}
