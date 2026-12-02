package net.methanium.veiled.config.model;

public enum LocatorBarMode {
    OFF, DOTS, HEADS;

    public boolean enabled() { return this != OFF; }
}
