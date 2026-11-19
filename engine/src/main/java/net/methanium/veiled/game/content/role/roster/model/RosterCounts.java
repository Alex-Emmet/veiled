package net.methanium.veiled.game.content.role.roster.model;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


public record RosterCounts(
    int villagers,
    int burdeners,
    int accomplices,
    int instigators,
    int neutrals
) {
    public RosterCounts(int villagers, int burdeners, int accomplices, int instigators) {
        this(villagers, burdeners, accomplices, instigators, 0);
    }

    public int get(
        RoleArchetype archetype
    ) {
        return switch (archetype) {
            case VILLAGER -> villagers;
            case BURDENER -> burdeners;
            case ACCOMPLICE -> accomplices;
            case INSTIGATOR -> instigators;
            case NEUTRAL -> neutrals;
        };
    }

    public int total() {
        return villagers
            + burdeners
            + accomplices
            + instigators
            + neutrals;
    }
}
