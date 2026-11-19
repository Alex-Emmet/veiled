package net.methanium.veiled.server;

import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.observer.ClientObserverGrimoireState;
import net.methanium.veiled.client.observer.ClientObserverInventory;
import net.methanium.veiled.client.observer.ObserverBookScreen;
import net.methanium.veiled.client.observer.ObserverInventoryScreen;
import net.methanium.veiled.client.observer.ObserverReferenceNavigation;
import net.methanium.veiled.client.screen.book.screen.GrimoireScreen;
import net.methanium.veiled.client.screen.inventory.HotbarScreenTestAccess;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import com.mojang.blaze3d.platform.InputConstants;

@SuppressWarnings("UnstableApiUsage")
public final class ObserverReferenceClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var match = new ObserverTestMatch[1];
        var operator = new net.methanium.veiled.fixtures.OperatorElevation();
        var participant = UUID.randomUUID();
        var spawn = new PositionRegion(.5, -60, .5, 0, 0, 1);
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort());
                var connection = world.connect()) {
            context.waitFor(client -> client.player != null && client.gui.screen() == null);
            var playerId = context.computeOnClient(client -> client.player.getUUID());
            try {
                world.runOnServer(server -> {
                    var manager = ServerRuntime.get(server);
                    match[0] = new ObserverTestMatch(manager, server.overworld(), spawn, List.of(participant));
                    match[0].session.player(participant).setTeamOverride(net.methanium.veiled.game.content.role.definition.Team.BAD);
                    manager.observerLifecycle().observe(server.getPlayerList().getPlayer(playerId), ObserverMode.NORMAL);
                });
                context.waitFor(client -> ClientAudienceState.inObservedMatch() && ClientRoomState.view() != null);
                context.runOnClient(client -> {
                    var menu = client.player.containerMenu;
                    var book = new ObserverBookScreen(null, ClientAudienceState.matchId());
                    client.gui.setScreen(book);
                    if (client.player.containerMenu != menu) throw new AssertionError("Observer book opened a container");
                    var staleData = new net.methanium.veiled.server.item.inventory.ObserverInventoryMenu.OpeningData(
                        ClientRoomState.view().roomEpoch(), ClientAudienceState.matchId(),
                        ClientAudienceState.observerSessionId(), UUID.randomUUID());
                    var staleMenu = new net.methanium.veiled.server.item.inventory.ObserverInventoryMenu(127, client.player.getInventory(), staleData);
                    var staleScreen = new ObserverInventoryScreen(staleMenu, client.player, net.minecraft.network.chat.Component.empty());
                    if (ClientObserverInventory.acceptScreen(client, staleScreen) || client.gui.screen() != book
                            || client.player.containerMenu != menu)
                        throw new AssertionError("Stale inventory response replaced the current screen or menu");
                    client.gui.setScreen(null);
                });
                context.getInput().pressKey(options -> options.keyInventory);
                context.waitFor(client -> client.gui.screen() instanceof ObserverInventoryScreen);
                context.waitFor(client -> client.gui.screen() instanceof ObserverInventoryScreen screen
                    && screen.getMenu().slots.stream().anyMatch(slot -> slot.getItem().getItem() == net.methanium.veiled.item.VeiledItems.GRIMOIRE));
                context.runOnClient(client -> {
                    var screen = (ObserverInventoryScreen) client.gui.screen();
                    var menu = screen.getMenu();
                    int index = -1;
                    for (int i = 0; i < menu.slots.size(); i++) {
                        if (menu.getSlot(i).getItem().getItem() == net.methanium.veiled.item.VeiledItems.GRIMOIRE) { index = i; break; }
                    }
                    if (index < 0) throw new AssertionError("Observer menu has no Grimoire");
                    var slot = menu.getSlot(index);
                    screen.mouseClicked(new MouseButtonEvent(HotbarScreenTestAccess.x(screen.width) + slot.x + 8,
                        HotbarScreenTestAccess.y(screen.height) + slot.y + 8,
                        new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                });
                context.waitFor(client -> client.gui.screen() instanceof GrimoireScreen && ClientObserverGrimoireState.view() != null
                    && net.methanium.veiled.client.setup.ClientBookReferenceState.role(ClientAudienceState.matchId(), "soldier").isPresent());
                context.runOnClient(client -> {
                    var grimoire = ClientObserverGrimoireState.view();
                    var publicView = ClientAudienceState.view().match();
                    for (var player : publicView.players()) {
                        if (!player.name().equals(grimoire.names().get(player.id())))
                            throw new AssertionError("Grimoire names do not match its public view");
                    }
                    var entry = grimoire.entries().stream().filter(value -> value.player().equals(participant)).findFirst().orElseThrow();
                    if (!entry.team().equals("BAD")) throw new AssertionError("Grimoire ignored the player's effective team");
                    var role = net.methanium.veiled.client.setup.ClientBookReferenceState.role(ClientAudienceState.matchId(), entry.roleId()).orElseThrow();
                    var roleScreen = new net.methanium.veiled.client.screen.book.screen.RoleInfoScreen(client.gui.screen(), role);
                    var roleRequest = ObserverReferenceNavigation.request(client.gui.screen());
                    if (roleRequest == null || !roleRequest.equals(ObserverReferenceNavigation.request(roleScreen)))
                        throw new AssertionError("Role child lost subscription identity");
                    client.gui.setScreen(roleScreen);
                    var child = new ObserverBookScreen(roleScreen, ClientAudienceState.matchId());
                    var request = ObserverReferenceNavigation.request(client.gui.screen());
                    if (request == null || !request.equals(ObserverReferenceNavigation.request(child)))
                        throw new AssertionError("Reference child lost subscription identity");
                    client.gui.setScreen(child);
                });
                world.runOnServer(server -> {
                    var manager = ServerRuntime.get(server);
                    var player = server.getPlayerList().getPlayer(playerId);
                    var binding = manager.observerLifecycle().toolkit().binding(playerId);
                    manager.observerLifecycle().observe(player, ObserverMode.NORMAL);
                    if (!binding.equals(manager.observerLifecycle().toolkit().binding(playerId)))
                        throw new AssertionError("Repeated observation replaced the reference binding");
                    match[0].session.player(participant).setTeamOverride(net.methanium.veiled.game.content.role.definition.Team.GOOD);
                    manager.tick();
                });
                context.waitFor(client -> {
                    var detail = ClientObserverGrimoireState.view();
                    return detail != null && detail.entries().stream()
                        .anyMatch(value -> value.player().equals(participant) && value.team().equals("GOOD"));
                });
                context.runOnClient(client -> checkClockSamples(participant));
                world.runOnServer(server -> ServerRuntime.get(server).observerLifecycle().leave(server.getPlayerList().getPlayer(playerId)));
                context.waitFor(client -> !ClientAudienceState.inObservedMatch());
                context.waitFor(client -> client.gui.screen() == null);
                world.runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(playerId);
                    operator.grant(server, player);
                    ServerRuntime.get(server).observerLifecycle().observe(player, ObserverMode.ADMIN);
                });
                context.waitFor(client -> ClientAudienceState.inObservedMatch() && !ClientAudienceState.isLocalOrdinaryObserver()
                    && client.player != null && client.player.isCreative());
                context.getInput().pressKey(options -> options.keyInventory);
                context.waitFor(client -> client.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen);
            } finally {
                world.runOnServer(server -> {
                    try { if (match[0] != null) match[0].close(); }
                    finally {
                        operator.restore(server);
                    }
                });
            }
        }
    }
    private static void checkClockSamples(UUID voter) {
        var source = ClientAudienceState.view().match();
        var prior = net.methanium.veiled.client.observer.ClientObserverMeetingState.view();
        long revision = prior == null ? 1 : prior.meetingRevision() + 1;
        long events = prior == null ? 1 : prior.eventRevision() + 1;
        var first = clockSample(source, voter, revision, events, source.revision() + 1, 200, 100, false);
        var newer = clockSample(source, voter, revision, events, source.revision() + 1, 220, 80, false);
        net.methanium.veiled.client.observer.ClientObserverMeetingState.receive(first);
        net.methanium.veiled.client.observer.ClientObserverMeetingState.receive(newer);
        long remaining = net.methanium.veiled.client.observer.ClientObserverMeetingState.remainingTicks();
        var detail = clockSample(source, voter, revision, events + 1, source.revision() + 1, 210, 90, false);
        net.methanium.veiled.client.observer.ClientObserverMeetingState.receive(detail);
        if (net.methanium.veiled.client.observer.ClientObserverMeetingState.view() != detail
                || ClientAudienceState.view().match().sampledTick() != 220
                || net.methanium.veiled.client.observer.ClientObserverMeetingState.remainingTicks() > remaining)
            throw new AssertionError("Detail receipt rewrote its paired sample or rewound a compatible clock");
        var duplicate = clockSample(source, voter, revision, events + 1, source.revision() + 1, 220, 80, false);
        net.methanium.veiled.client.observer.ClientObserverMeetingState.receive(duplicate);
        if (net.methanium.veiled.client.observer.ClientObserverMeetingState.view() != detail)
            throw new AssertionError("Duplicate clock sample replaced the recorded detail frame");
        var paused = clockSample(source, voter, revision, events + 1, source.revision() + 2, 220, 80, true);
        net.methanium.veiled.client.observer.ClientObserverMeetingState.receive(paused);
        if (net.methanium.veiled.client.observer.ClientObserverMeetingState.remainingTicks() != 80)
            throw new AssertionError("Paused meeting clock did not hold its sampled value");
        var resumed = clockSample(source, voter, revision, events + 1, source.revision() + 3, 220, 80, false);
        net.methanium.veiled.client.observer.ClientObserverMeetingState.receive(resumed);
        if (net.methanium.veiled.client.observer.ClientObserverMeetingState.view() != resumed)
            throw new AssertionError("Resume at the same logical tick was discarded");
    }

    private static net.methanium.veiled.network.payload.observer.ObserverMeetingPayload clockSample(
            net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView source, UUID voter,
            long meetingRevision, long events, long publicRevision, long tick, long remaining, boolean paused) {
        var view = new net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView(source.matchId(), publicRevision,
            tick, source.phase(), source.round(), source.ticksRemaining(), source.players(), source.publicActions(),
            source.publicRoster(), source.publicParameters(), source.tableLayout(), source.meeting(), source.clientTiming(),
            source.result(), source.publicDeclarations(), paused);
        var meeting = new net.methanium.veiled.game.mechanics.meeting.MeetingDisplaySnapshot(
            1, voter, List.of(voter), List.of(), voter, remaining, false);
        return new net.methanium.veiled.network.payload.observer.ObserverMeetingPayload(ClientRoomState.view().roomEpoch(),
            ClientAudienceState.observerSessionId(), meetingRevision, view, meeting, events, List.of());
    }

}
