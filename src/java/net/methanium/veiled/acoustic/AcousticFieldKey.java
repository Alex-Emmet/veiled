package net.methanium.veiled.acoustic;

public record AcousticFieldKey(int sourceIndex, AcousticMedium medium, AcousticMode mode, long geometryGeneration, long portalRevision) {}
