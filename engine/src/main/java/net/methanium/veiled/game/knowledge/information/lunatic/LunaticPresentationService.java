package net.methanium.veiled.game.knowledge.information.lunatic;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.history.information.KnowledgeGrantRecord;
import net.methanium.veiled.game.history.output.CommittedHistoryBatch;
import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.session.state.GameSession;

final class LunaticPresentationService {
    private final GameSession session;
    private final Map<LunaticEpisode, LunaticPresentedIdentity> links = new LinkedHashMap<>();

    LunaticPresentationService(GameSession session) {
        this.session = session;
    }

    void install(LunaticPresentedIdentity link) {
        var previous = links.get(link.recipient());
        if (previous != null) {
            if (!previous.equals(link)) throw new IllegalStateException("Starting Lunatic presentation already assigned");
            return;
        }

        var owner = session.player(link.recipient().playerId());
        var subject = session.player(link.subject());
        var observer = session.player(link.actionObserver());
        if (!session.selectedRoles().actual(owner.id(), "lunatic")
                || owner.roleGeneration() != link.recipient().roleGeneration()
                || subject.role().definition().archetype() != RoleArchetype.INSTIGATOR
                || observer.role().definition().archetype() != RoleArchetype.INSTIGATOR) {
            throw new IllegalArgumentException("Invalid starting Lunatic relationship");
        }

        var delivered = new KnowledgeEntry(ObservationType.PLAYER_ROLE, InformationSubject.player(subject.id()),
            InformationValue.role("lunatic"), "lunatic_identity", session.round(), session.phase());
        var delivery = UUID.nameUUIDFromBytes((session.matchId().value() + ":lunatic-presentation:" + link.recipient())
            .getBytes(StandardCharsets.UTF_8));
        session.views().mutate(() -> {
            links.put(link.recipient(), link);
            var fact = session.ledger().recordFact(session.factContext(),
                new LunaticPresentedIdentity.Assigned(link, HistoricalIdentity.from(subject)));
            if (session.journal() != null) {
                session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.LunaticPresentationAssigned(fact)));
            }
            owner.knowledge().addOnce(delivery, delivered);
            session.ledger().knowledgeGrant(session.factContext(), new KnowledgeGrantRecord(owner.id(), delivered.source(), delivered));
            session.views().publish(owner.id());
        });
    }

    Optional<LunaticPresentedIdentity> activeFor(UUID viewer) {
        var player = session.findPlayer(viewer);
        if (player == null || !session.selectedRoles().actual(viewer, "lunatic")) return Optional.empty();
        return Optional.ofNullable(links.get(new LunaticEpisode(viewer, player.roleGeneration())));
    }
}
