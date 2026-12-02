package net.methanium.veiled.game.mechanics.ability.definition;

import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;

import java.util.UUID;

import net.methanium.veiled.game.knowledge.memory.RuntimeMemory;

public final class AbilityInstance {
    private final UUID instanceId;

    private final AbilityDefinition definition;
    private final int roleGeneration;

    private int usesRemaining;

    private final RuntimeMemory memory = new RuntimeMemory();
    private AbilityExecutionMode executionMode = AbilityExecutionMode.NORMAL;
    private AbilityNature nature = AbilityNature.MECHANICAL;

    public AbilityNature nature() { return nature; }
    public void setNature(AbilityNature value) { nature = java.util.Objects.requireNonNull(value); }

    public AbilityInstance lockedCopy() {
        var copy = new AbilityInstance(instanceId, definition, roleGeneration);
        copy.usesRemaining = usesRemaining;
        copy.executionMode = executionMode;
        copy.nature = nature;
        copy.memory.copyFrom(memory);
        return copy;
    }

    public AbilityInstance(
        AbilityDefinition definition
    ) {
        this(UUID.randomUUID(), definition);
    }

    public AbilityInstance(UUID instanceId, AbilityDefinition definition) {
        this(instanceId, definition, 0);
    }

    public AbilityInstance(UUID instanceId, AbilityDefinition definition, int roleGeneration) {
        this.instanceId = instanceId;
        this.definition = definition;
        this.roleGeneration = roleGeneration;
        this.usesRemaining =
            definition.maximumUses();
    }

    public UUID instanceId() {
        return instanceId;
    }

    public int roleGeneration() { return roleGeneration; }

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

    public void setUsesRemaining(int uses) { usesRemaining = uses; }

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

    public void refundOneUse() {
        int maximum = definition.maximumUses();
        if (maximum > 0 && usesRemaining < maximum) usesRemaining++;
    }

    public void resetUses() {
        usesRemaining =
            definition.maximumUses();
    }
}
