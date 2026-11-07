package net.methanium.veiled.network.view;

public record RosterConfigurationView(int villagers, int burdeners, int accomplices, int instigators, int neutrals) {
    public RosterConfigurationView(int villagers, int burdeners, int accomplices, int instigators) {
        this(villagers, burdeners, accomplices, instigators, 0);
    }
}
