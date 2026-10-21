package net.methanium.veiled.map;

@FunctionalInterface
public interface PublicationFaultInjector {
    PublicationFaultInjector NONE = checkpoint -> {};
    void after(PublicationCheckpoint checkpoint);
}
