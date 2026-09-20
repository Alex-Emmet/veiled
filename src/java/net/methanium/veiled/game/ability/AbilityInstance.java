package net.methanium.veiled.game.ability;

import java.util.UUID;

import net.methanium.veiled.game.memory.RuntimeMemory;

public final class AbilityInstance {
    private final UUID instanceId =
        UUID.randomUUID();

    private final AbilityDefinition definition;

    private int usesRemaining;

    private final RuntimeMemory memory = new RuntimeMemory();
    private AbilityExecutionMode executionMode = AbilityExecutionMode.NORMAL;

    public AbilityInstance(
        AbilityDefinition definition
    ) {
        this.definition = definition;
        this.usesRemaining =
            definition.maximumUses();
    }

    public UUID instanceId() {
        return instanceId;
    }

    public AbilityDefinition definition() {
        return definition;
    }

    public boolean hasUses() {
        return usesRemaining < 0
            || usesRemaining > 0;
    }

    public int usesRemaining() {
        return usesRemaining;
    }

    public RuntimeMemory memory() {
        return memory;
    }

    public AbilityExecutionMode executionMode() { return executionMode; }
    public void setExecutionMode(AbilityExecutionMode mode) { executionMode = mode; }

    public void consume() {
        if (usesRemaining > 0) {
            usesRemaining--;
        }
    }

    public void resetUses() {
        usesRemaining =
            definition.maximumUses();
    }
}
