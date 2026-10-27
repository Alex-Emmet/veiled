package net.methanium.veiled.config;

public enum LocatorBarMode {
    OFF, DOTS, HEADS;

    public boolean enabled() { return this != OFF; }
}
