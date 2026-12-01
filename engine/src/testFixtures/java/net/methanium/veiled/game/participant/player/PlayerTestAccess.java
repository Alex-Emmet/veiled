package net.methanium.veiled.game.participant.player;

import java.util.List;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;

public final class PlayerTestAccess {
    private PlayerTestAccess() {}

    public static void setRole(GamePlayer player, RoleInstance role) {
        GamePlayer.RoleMutation.initialize(player, role, player.teamOverride(), List.of());
    }

    public static void setTeamOverride(GamePlayer player, Team team) {
        GamePlayer.RoleMutation.changeTeam(player, team);
    }

    public static void nextRoleGeneration(GamePlayer player) {
        GamePlayer.RoleMutation.install(player, player.roleGeneration(), player.role(), player.teamOverride(), player.abilities());
    }

    public static void addAbility(GamePlayer player, AbilityInstance ability) {
        GamePlayer.RoleMutation.grant(player, ability);
    }

    public static void removeAbility(GamePlayer player, AbilityInstance ability) {
        GamePlayer.RoleMutation.revoke(player, ability.instanceId());
    }

    public static void clearAbilities(GamePlayer player) {
        GamePlayer.RoleMutation.refreshApparentAbilities(player, List.of());
    }
}
