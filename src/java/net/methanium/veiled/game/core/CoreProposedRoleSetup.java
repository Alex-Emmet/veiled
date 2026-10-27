package net.methanium.veiled.game.core;

import net.methanium.veiled.game.role.RoleSetupHook;

final class CoreProposedRoleSetup {
    private CoreProposedRoleSetup() {}

    static RoleSetupHook mummer() {
        return new RoleSetupHook() {
            @Override public void initialSetup(net.methanium.veiled.game.GameSession session,
                    net.methanium.veiled.game.player.GamePlayer player, net.methanium.veiled.game.role.RoleInstance instance) {
                assignMummer(session, player, instance, false);
            }
            @Override public void onTransformInto(net.methanium.veiled.game.GameSession session,
                    net.methanium.veiled.game.player.GamePlayer player, net.methanium.veiled.game.role.RoleInstance instance) {
                assignMummer(session, player, instance, true);
            }
        };
    }

    private static void assignMummer(net.methanium.veiled.game.GameSession session,
            net.methanium.veiled.game.player.GamePlayer player, net.methanium.veiled.game.role.RoleInstance instance, boolean transformed) {
        var apparent = session.absentGoodRoles().reserve("mummer:" + player.id(), instance.definition());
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
