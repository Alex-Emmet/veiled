package net.methanium.veiled.game.role;

public record RosterCounts(
    int villagers,
    int burdeners,
    int accomplices,
    int instigators
) {
    public int get(
        RoleArchetype archetype
    ) {
        return switch (archetype) {
            case VILLAGER -> villagers;
            case BURDENER -> burdeners;
            case ACCOMPLICE -> accomplices;
            case INSTIGATOR -> instigators;
        };
    }

    public int total() {
        return villagers
            + burdeners
            + accomplices
            + instigators;
    }
}