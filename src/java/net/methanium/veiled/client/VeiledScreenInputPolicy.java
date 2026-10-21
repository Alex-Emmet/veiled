package net.methanium.veiled.client;

public interface VeiledScreenInputPolicy {
    default boolean allowMovement() { return false; }
    default boolean allowGameplayHotkeys() { return false; }
}
