package net.methanium.veiled.presentation.recap.model;

public record ResultEdge(long fromEvent, long toEvent, Relationship relationship) {
    public enum Relationship { CAUSED, ENABLED, PRESERVED_LINEAGE, BLOCKED, RELEASED, PRECEDED, JOINTLY_DECIDED }
}
