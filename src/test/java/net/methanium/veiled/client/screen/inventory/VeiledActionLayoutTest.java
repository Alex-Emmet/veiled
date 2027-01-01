package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.diagram.DiagramInteractionController;

import net.methanium.veiled.client.screen.widgets.UiRect;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VeiledActionLayoutTest {
    @Test void paginationKeepsEveryGroupWhole() {
        var entry = new EarlyEndActionBarEntry();
        var button = new ActionButtonSpec(ActionButtonOperation.USE, entry.name(), true, null);
        var group = new ActionButtonGroup(entry, java.util.List.of(button, button));
        var groups = java.util.List.of(group, group, group);
        var pages = VeiledActionLayout.paginate(groups, 84, ActionButtonGroup::height);
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(groups.subList(0, 2), groups.subList(2, 3)), pages);
        assertTrue(VeiledActionLayout.paginate(groups, 39, ActionButtonGroup::height).isEmpty());
    }

    @Test void nominationHasNoTargetProgressTexture() {
        var nomination = new NominationActionBarEntry(new net.methanium.veiled.network.view.gameplay.participant.NominationView(
            true, 1, net.methanium.veiled.game.mechanics.ability.target.TargetSpec.publicPlayer(true, true), java.util.List.of()));
        var group = ActionButtonGroup.from(nomination, new DiagramInteractionController(), false);
        org.junit.jupiter.api.Assertions.assertNull(group.buttons().getFirst().progress());
    }
}
