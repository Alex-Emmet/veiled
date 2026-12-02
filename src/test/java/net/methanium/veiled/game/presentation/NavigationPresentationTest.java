package net.methanium.veiled.game.presentation;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.navigation.*;

import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.methanium.veiled.client.navigation.NavigationPathRenderer;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationRoutePayload;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.position.PositionTiming;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class NavigationPresentationTest {
    @Test void personalArrivalCountdownAndRouteExpireWithAssignmentsAndPhases() {
        var session = TestSessionFactory.createConfiguredRoles("chef", "imp", "chef");
        var player = session.players().getFirst();
        var target = new PositionRegion(5, 0, 5, 0, 0, 1);
        SessionTestAccess.beginMeeting(session, 100);
        session.positionController().assignAndTransition(player.id(),
            PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, target), 100, new PositionTiming(80));
        var views = new PlayerViewService();
        var view = views.build(session, player.id());
        var guidance = new NavigationRoutePayload(session.matchId().value(), session.phase(), view.requiredPosition(),
            new NavigationRoute(List.of(Vec3.ZERO, new Vec3(5, 0, 5))));
        assertTrue(NavigationPathRenderer.matches(guidance, view));
        ClientUiState.onViewChanged(null, view);
        assertEquals(80, ClientUiState.arrivalRemainingTicks());
        assertNull(views.build(session, session.players().get(1).id()).requiredPosition());

        session.positionController().assign(player.id(), PositionAssignments.free(PositionKind.FREE, target));
        var cancelled = views.build(session, player.id());
        assertFalse(NavigationPathRenderer.matches(guidance, cancelled));
        ClientUiState.onViewChanged(view, cancelled);
        assertEquals(0, ClientUiState.arrivalRemainingTicks());

        session.positionController().assignAndTransition(player.id(),
            PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, target), 100, new PositionTiming(80));
        SessionTestAccess.beginFreeDay(session, 110);
        assertFalse(NavigationPathRenderer.matches(guidance, views.build(session, player.id())));
    }
}
