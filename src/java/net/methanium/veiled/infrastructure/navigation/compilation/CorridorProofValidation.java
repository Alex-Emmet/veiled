package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationMovementProfile;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.CorridorTransition;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.DirectedCorridor;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Corridor;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.AuthoredNavigation.OwnerKind;
import net.methanium.veiled.map.persistence.PathSourceRepository.Approach;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.persistence.PathSourceRepository.Kind;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;

public final class CorridorProofValidation {
    private final LinearAuthoredCorridor.Request request;
    private int section;

    private CorridorProofValidation(LinearAuthoredCorridor.Request request) {
        this.request = request;
    }

    public DirectedCorridor envelope() { return request.corridor().envelope(); }

    public void verifyEnvelope(DirectedCorridor evidence) throws IOException {
        if (!envelope().equals(evidence)) throw invalid("Road corridor envelope differs from pinned source");
    }

    public static CorridorProofValidation connection(View source, UUID id, Direction direction,
            Point from, Point to, NavigationMovementProfile profile) throws IOException {
        boolean forward = direction == Direction.FORWARD;
        var link = forward ? new PathLink(id, from.id(), to.id(), PathLink.Direction.FORWARD)
            : new PathLink(id, to.id(), from.id(), PathLink.Direction.BOTH);
        var request = AuthoredCorridorInputs.link(source, link, direction, from, to, profile)
            .orElseThrow(() -> invalid("Missing directed source corridor or endpoint gate"));
        return new CorridorProofValidation(request);
    }

    public static CorridorProofValidation approach(View source, UUID approval, Destination destination, Point from,
            NavigationMovementProfile profile) throws IOException {
        var request = AuthoredCorridorInputs.approach(source, new Approach(approval, destination.id(), from.id()),
            destination, from, profile).orElseThrow(() -> invalid("Missing explicit source approach corridor or gate"));
        return new CorridorProofValidation(request);
    }

    public static DirectedCorridor approachEnvelope(View source, UUID corridorId, UUID destinationId, Point from,
            NavigationMovementProfile profile) throws IOException {
        var row = source.authored(Kind.CORRIDOR, corridorId).orElseThrow(() -> invalid("Missing source terminal corridor"));
        if (!(row instanceof Corridor corridor) || corridor.owner().kind() != OwnerKind.APPROACH)
            throw invalid("Terminal corridor lacks an approach owner");
        var destination = source.destination(destinationId).orElseThrow(() -> invalid("Missing source road destination"));
        return approach(source, corridor.owner().id(), destination, from, profile).envelope();
    }

    public void start(NavigationNode node) throws IOException {
        if (!request.startsAt(node)) throw invalid("Road witness starts outside its corridor entry gate");
    }

    public void accept(NavigationNode start, NavigationPage.Arc arc, CorridorTransition evidence) throws IOException {
        if (evidence.fromSection() != section) throw invalid("Road witness changes corridor state between pieces");
        var corridor = request.corridor();
        for (var transition : corridor.transitions(start.position(), arc, section)) {
            if (transition.section() != evidence.toSection()) continue;
            var certified = corridor.proof(section, transition.section(), transition.trace()).evidence();
            if (certified.equals(evidence)) {
                section = transition.section();
                return;
            }
        }
        throw invalid("Road corridor proof differs from certified physical movement");
    }

    public void finish(NavigationNodeRef ref, NavigationNode node) throws IOException {
        if (section != request.corridor().finalSection() || !request.goal().accepts(ref, node))
            throw invalid("Road witness ends before its corridor goal");
    }

    private static InvalidNavigationArtifactException invalid(String reason) {
        return new InvalidNavigationArtifactException(reason);
    }
}
