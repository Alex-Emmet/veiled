package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

record PlayerDiagramStyle(double executionArcRadians, double nodeSize, double faceSize, double nodeGap,
        double executionSlotGap, double minimumRadius, double clockwiseSize, double centerGap,
        double preferredRadiusMultiplier, double hitSize) {
    static final PlayerDiagramStyle DEFAULT = new PlayerDiagramStyle(Math.toRadians(100.0), 14.0, 8.0, 4.0, 3.0, 30.0, 48.0, 2.0, 2.0, 20.0);

    PlayerDiagramStyle {
        if (executionArcRadians <= 0.0 || executionArcRadians >= Math.PI * 2.0) {
            throw new IllegalArgumentException("Execution arc must be between 0 and 2π");
        }
        if (nodeSize <= 0.0) throw new IllegalArgumentException("Node size must be positive");
        if (faceSize <= 0.0 || faceSize > nodeSize) throw new IllegalArgumentException("Face size must be positive and no larger than the node");
        if (nodeGap < 0.0 || executionSlotGap < 0.0 || centerGap < 0.0) throw new IllegalArgumentException("Diagram gaps cannot be negative");
        if (clockwiseSize <= 0.0) throw new IllegalArgumentException("Clockwise icon size must be positive");
        if (minimumRadius <= 0.0) throw new IllegalArgumentException("Minimum radius must be positive");
        if (preferredRadiusMultiplier < 1.0) throw new IllegalArgumentException("Preferred radius multiplier cannot shrink the safe radius");
        if (hitSize <= 0.0) throw new IllegalArgumentException("Hit size must be positive");
    }
}
