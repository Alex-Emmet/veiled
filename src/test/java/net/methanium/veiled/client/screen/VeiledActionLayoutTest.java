package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VeiledActionLayoutTest {
    @Test void alternativesTouchAndDifferentGroupsRetainTheirGap() {
        var entry = new EarlyEndActionBarEntry();
        var button = new ActionButtonSpec(ActionButtonOperation.USE, entry.name(), true, null);
        var group = new ActionButtonGroup(entry, java.util.List.of(button, button));
        var groups = java.util.List.of(group, group);
        var bounds = new UiRect(8, 52, 157, 240);
        var use = VeiledActionLayout.groupButtonSlot(bounds, groups, 0, 0);
        var skip = VeiledActionLayout.groupButtonSlot(bounds, groups, 0, 1);
        var next = VeiledActionLayout.groupButtonSlot(bounds, groups, 1, 0);
        org.junit.jupiter.api.Assertions.assertEquals(use.bottom(), skip.top());
        org.junit.jupiter.api.Assertions.assertEquals(VeiledActionLayout.ACTION_GAP, next.top() - skip.bottom());
    }

    @Test void paginationKeepsEveryGroupWholeAndReservesControls() {
        var entry = new EarlyEndActionBarEntry();
        var button = new ActionButtonSpec(ActionButtonOperation.USE, entry.name(), true, null);
        var group = new ActionButtonGroup(entry, java.util.List.of(button, button));
        var groups = java.util.List.of(group, group, group);
        var pages = VeiledActionLayout.paginate(groups, 84, ActionButtonGroup::height);
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(groups.subList(0, 2), groups.subList(2, 3)), pages);
        assertTrue(VeiledActionLayout.paginate(groups, 39, ActionButtonGroup::height).isEmpty());
        UiRect rail = new UiRect(8, 52, 157, 300);
        var grid = VeiledActionLayout.calculateGrid(rail, 1);
        assertTrue(grid.bounds().bottom() + 20 < VeiledActionLayout.contextSlot(rail, 1, 0).top());
    }

    @Test void nominationHasNoTargetProgressTexture() {
        var nomination = new NominationActionBarEntry(new net.methanium.veiled.network.view.NominationView(
            true, 1, net.methanium.veiled.game.ability.TargetSpec.publicPlayer(true, true), java.util.List.of()));
        var group = ActionButtonGroup.from(nomination, new DiagramInteractionController(new NoopSink()), false);
        org.junit.jupiter.api.Assertions.assertNull(group.buttons().getFirst().progress());
    }

    private static final class NoopSink implements ClientActionSink {
        @Override public void selectAbility(java.util.UUID id, net.methanium.veiled.game.ability.AbilityTarget target) {}
        @Override public void clearDecision(java.util.UUID id) {}
        @Override public void passAbility(java.util.UUID id) {}
        @Override public void nominate(java.util.UUID player) {}
        @Override public void callEarlyEnd() {}
        @Override public void answerPrompt(java.util.UUID prompt, net.methanium.veiled.game.ability.AbilityTarget target) {}
        @Override public void skipPrompt(java.util.UUID prompt) {}
    }

    @Test
    void contextControlsDoNotOverlap() {
        UiRect rail = new UiRect(8, 52, 88, 210);
        UiRect first = VeiledActionLayout.contextSlot(rail, 4, 0);
        UiRect second = VeiledActionLayout.contextSlot(rail, 4, 1);
        assertTrue(first.bottom() <= second.top());
    }

    @Test
    void everyPageSlotAndContextControlFitsVertically() {
        for (int height : new int[] { 110, 158, 220, 400 }) {
            UiRect rail = new UiRect(8, 52, 88, 52 + height);
            for (int count = 0; count <= 4; count++) {
                var grid = VeiledActionLayout.calculateGrid(rail, count);
                var entry = new EarlyEndActionBarEntry();
                var button = new ActionButtonSpec(ActionButtonOperation.USE, entry.name(), true, null);
                var group = new ActionButtonGroup(entry, java.util.List.of(button, button));
                var pages = VeiledActionLayout.paginate(java.util.Collections.nCopies(7, group),
                    grid.bounds().height(), ActionButtonGroup::height);
                for (var page : pages) for (int i = 0; i < page.size(); i++) {
                    for (int j = 0; j < page.get(i).buttons().size(); j++) {
                        var slot = VeiledActionLayout.groupButtonSlot(grid.bounds(), page, i, j);
                        assertTrue(slot.top() >= grid.bounds().top());
                        assertTrue(slot.bottom() <= grid.bounds().bottom());
                        assertTrue(slot.left() >= rail.left());
                        assertTrue(slot.right() <= rail.right());
                    }
                }
                for (int i = 0; i < count; i++) {
                    var slot = VeiledActionLayout.contextSlot(rail, count, i);
                    assertTrue(slot.top() >= rail.top());
                    assertTrue(slot.bottom() <= rail.bottom());
                    if (grid.pageSize() > 0) assertTrue(grid.bounds().bottom() + 20 <= slot.top());
                }
            }
        }
    }

    @Test
    void shortRailsRequestCompactPresentationInsteadOfClipping() {
        UiRect rail = new UiRect(8, 52, 88, 100);
        org.junit.jupiter.api.Assertions.assertFalse(VeiledActionLayout.contextFits(rail, 4));
        org.junit.jupiter.api.Assertions.assertEquals(0, VeiledActionLayout.calculateGrid(rail, 4).pageSize());
        org.junit.jupiter.api.Assertions.assertTrue(VeiledActionLayout.contextFits(rail, 1));
    }
}
