package net.methanium.veiled.game.content.role.definition;

public record RoleIdentitySpec(RoleTextKeys text, Team team, RoleArchetype archetype, RoleScores scores,
        RoleArchetype rosterArchetype) {
    public RoleIdentitySpec(RoleTextKeys text, Team team, RoleArchetype archetype, RoleScores scores) {
        this(text, team, archetype, scores, archetype);
    }

    public RoleIdentitySpec {
        if (scores == null) scores = RoleScores.UNSCORED;
        if (rosterArchetype == null) rosterArchetype = archetype;
    }
}
