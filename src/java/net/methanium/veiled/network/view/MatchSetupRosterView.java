package net.methanium.veiled.network.view;

public record MatchSetupRosterView(String sourcePresetId, int playerCount, int villagers,
        int burdeners, int accomplices, int instigators, int neutrals, int possibleRoleCount, boolean valid) {}
