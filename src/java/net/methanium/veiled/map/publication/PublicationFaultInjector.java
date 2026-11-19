package net.methanium.veiled.map.publication;

@FunctionalInterface
public interface PublicationFaultInjector {
    PublicationFaultInjector NONE = checkpoint -> {};
    void after(PublicationCheckpoint checkpoint);
}
