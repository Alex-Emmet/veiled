package net.methanium.veiled.client.screen;

import net.methanium.veiled.game.ability.TargetLifeView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PlayerPublicView;

enum ClientTargetBlock { NONE, SELF_NOT_ALLOWED, PUBLICLY_DEAD, ALREADY_ON_EXECUTION_BOARD, NOMINATION_RULE_BLOCKED }

record ClientTargetEligibility(ClientTargetBlock block) {
    boolean selectable() { return block == ClientTargetBlock.NONE; }

    static ClientTargetEligibility evaluate(PlayerGameView view, DiagramInteractionSnapshot interaction,
            PlayerPublicView player) {
        var spec = interaction.targetSpec();
        if (spec == null) return new ClientTargetEligibility(ClientTargetBlock.NONE);
        if (!spec.allowSelf() && player.id().equals(view.selfId()))
            return new ClientTargetEligibility(ClientTargetBlock.SELF_NOT_ALLOWED);
        if (spec.livingOnly()) {
            boolean known = player.id().equals(view.selfId()) || spec.lifeView() == TargetLifeView.PUBLIC;
            if (known && !player.alive()) return new ClientTargetEligibility(ClientTargetBlock.PUBLICLY_DEAD);
        }
        if (interaction.nomination() && view.meeting().boardOccupants().contains(player.id()))
            return new ClientTargetEligibility(ClientTargetBlock.ALREADY_ON_EXECUTION_BOARD);
        if (interaction.nomination() && view.nomination().blockedTargets().contains(player.id()))
            return new ClientTargetEligibility(ClientTargetBlock.NOMINATION_RULE_BLOCKED);
        return new ClientTargetEligibility(ClientTargetBlock.NONE);
    }
}
