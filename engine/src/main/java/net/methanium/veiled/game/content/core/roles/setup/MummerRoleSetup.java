package net.methanium.veiled.game.content.core.roles.setup;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.role.setup.RoleSetupHook;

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
        instance.setApparentDefinition(apparent);
        instance.setFunctionalDefinition(apparent);
        player.nextRoleGeneration();
        for (var ability : player.abilities()) session.actions().invalidateAbility(ability.instanceId());
        player.abilities().clear();
        for (String id : apparent.abilityIds()) player.abilities().add(session.newAbilityInstance(player, session.content().ability(id)));
        if (transformed) apparent.setupHook().onTransformInto(session, player, instance);
        else apparent.setupHook().initialSetup(session, player, instance);
    }
}
