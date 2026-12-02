package net.methanium.veiled.game.content.core.roles.setup;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.role.setup.RoleSetupHook;
import net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles;
import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;

public final class MummerRoleSetup {
    private MummerRoleSetup() {}

    public static RoleSetupHook mummer() {
        return new RoleSetupHook() {
            @Override public void initialSetup(net.methanium.veiled.game.session.state.GameSession session,
                    net.methanium.veiled.game.participant.player.GamePlayer player, net.methanium.veiled.game.content.role.definition.RoleInstance instance) {
                assignMummer(session, player, instance, false);
            }
            @Override public void onTransformInto(net.methanium.veiled.game.session.state.GameSession session,
                    net.methanium.veiled.game.participant.player.GamePlayer player, net.methanium.veiled.game.content.role.definition.RoleInstance instance) {
                assignMummer(session, player, instance, true);
            }
        };
    }

    private static void assignMummer(net.methanium.veiled.game.session.state.GameSession session,
            net.methanium.veiled.game.participant.player.GamePlayer player, net.methanium.veiled.game.content.role.definition.RoleInstance instance, boolean transformed) {
        var apparent = transformed
            ? session.absentGoodRoles().transformedAppearance(player.id(), instance.definition(), player.roleGeneration())
            : session.absentGoodRoles().startingAppearance(player.id());
        ApparentRoleProfiles.installSetupProfile(session, player, apparent, AbilityExecutionMode.NORMAL);
        if (transformed) apparent.setupHook().onTransformInto(session, player, instance);
        else apparent.setupHook().initialSetup(session, player, instance);
    }
}
