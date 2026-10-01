package net.methanium.veiled.client.screen;

import net.methanium.veiled.game.ability.TargetLifeView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PlayerPublicView;

enum ClientTargetBlock { NONE, SELF_NOT_ALLOWED, PUBLICLY_DEAD, PUBLICLY_ALIVE, EXCLUDED, ALREADY_ON_EXECUTION_BOARD, NOMINATION_RULE_BLOCKED }

record ClientTargetEligibility(ClientTargetBlock block) {
    boolean selectable() { return block == ClientTargetBlock.NONE; }

    static ClientTargetEligibility evaluate(PlayerGameView view, DiagramInteractionSnapshot interaction,
            PlayerPublicView player) {
        var spec = interaction.targetSpec();
        if (spec == null) return new ClientTargetEligibility(ClientTargetBlock.NONE);
        if (!spec.allowSelf() && player.id().equals(view.selfId()))
            return new ClientTargetEligibility(ClientTargetBlock.SELF_NOT_ALLOWED);
        if (spec.excludedPlayers().contains(player.id())) return new ClientTargetEligibility(ClientTargetBlock.EXCLUDED);
        boolean known = player.id().equals(view.selfId()) || spec.lifeView() == TargetLifeView.PUBLIC
            || spec.life() == net.methanium.veiled.game.ability.TargetLifeRequirement.DEAD;
        if (known && !spec.life().allows(player.alive())) {
            return new ClientTargetEligibility(player.alive() ? ClientTargetBlock.PUBLICLY_ALIVE : ClientTargetBlock.PUBLICLY_DEAD);
        }
        if (interaction.nomination() && view.meeting().boardOccupants().contains(player.id()))
            return new ClientTargetEligibility(ClientTargetBlock.ALREADY_ON_EXECUTION_BOARD);
        if (interaction.nomination() && view.nomination().blockedTargets().contains(player.id()))
            return new ClientTargetEligibility(ClientTargetBlock.NOMINATION_RULE_BLOCKED);
        return new ClientTargetEligibility(ClientTargetBlock.NONE);
    }
}
