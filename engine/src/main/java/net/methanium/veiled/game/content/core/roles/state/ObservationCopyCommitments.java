package net.methanium.veiled.game.content.core.roles.state;

import java.util.HashSet;
import java.util.Set;
import net.methanium.veiled.game.knowledge.information.delivery.InformationProvenance;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.knowledge.information.value.InformationValueType;
import net.methanium.veiled.game.session.state.GameSession;

final class ObservationCopyCommitments {
    private final GameSession session;
    private final Set<SelectedRoleState.Collection> consumed = new HashSet<>();

    ObservationCopyCommitments(GameSession session) { this.session = session; }

    void copy(Observation observation) {
        long delivery = session.ledger().latestFactId();
        if (observation.sourceAbilityId().startsWith("collector_copy/") || observation.deliveredValue().type() == InformationValueType.GRIMOIRE) return;
        for (var collection : session.ledger().factValues(SelectedRoleState.Collection.class)) {
            if (collection.selectedRound() != observation.sourceRound()
                    || !collection.target().equals(observation.observer())
                    || consumed.contains(collection) || !session.player(collection.source()).alive()) continue;
            consumed.add(collection);
            session.information().deliverCopy(new Observation(observation.type(), collection.source(), observation.subject(),
                observation.deliveredValue(), observation.deliveredValue(), InformationRecipientPolicy.ALIVE_ONLY,
                observation.sourceRound(), observation.sourcePhase(), "collector_copy/" + observation.sourceAbilityId(), false,
                InformationProvenance.empty(), observation.candidates(), observation.executionId(), observation.generationFactId(),
                new net.methanium.veiled.game.knowledge.information.delivery.InformationValidity.Always()));
            session.ledger().causalFact(session.factContext(), new SelectedRoleState.ObservationCopied(delivery, collection.source(), observation.observer()));
            session.views().publish(collection.source());
        }
    }
}
