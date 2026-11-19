package net.methanium.veiled.game.content.role.definition;

public record RoleIdentitySpec(RoleTextKeys text, Team team, RoleArchetype archetype, RoleScores scores) {
    public RoleIdentitySpec { if (scores == null) scores = RoleScores.UNSCORED; }
}
