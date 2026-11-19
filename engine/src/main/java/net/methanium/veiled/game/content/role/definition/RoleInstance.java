package net.methanium.veiled.game.content.role.definition;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import net.methanium.veiled.game.knowledge.memory.RuntimeMemory;

public final class RoleInstance {
    private final RoleDefinition startingDefinition;
    private RoleDefinition currentDefinition;
    private RoleDefinition apparentDefinition;
    private RoleDefinition functionalDefinition;
    private final RuntimeMemory memory = new RuntimeMemory();

    public RoleInstance(
        RoleDefinition definition
    ) {
        this.startingDefinition = definition;
        this.currentDefinition = definition;
        this.apparentDefinition = definition;
    }

    public RoleDefinition definition() {
        return currentDefinition;
    }

    public RoleInstance(RoleDefinition starting, RoleDefinition current, RoleDefinition apparent) {
        startingDefinition = starting;
        currentDefinition = current;
        apparentDefinition = apparent;
    }

    public RoleDefinition startingDefinition() { return startingDefinition; }
    public RoleDefinition apparentDefinition() { return apparentDefinition; }
    public RoleDefinition functionalDefinition() { return functionalDefinition == null ? currentDefinition : functionalDefinition; }
    public void setFunctionalDefinition(RoleDefinition definition) { functionalDefinition = definition; }
    public void setCurrentDefinition(RoleDefinition role) { currentDefinition = role; }
    public void setApparentDefinition(RoleDefinition role) { apparentDefinition = role; }

    public RuntimeMemory memory() {
        return memory;
    }
}
