package net.methanium.veiled.game.content.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathSource;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;

class CorePublicNightHistoryTest {
    @Test
    void frozenCoronerIgnoresHistoryAppendedAfterItsCutoff() {
        var session = ExpandedRoleTestSupport.session("imp", "monk", "chef", "saint", "poisoner");
        SessionTestAccess.advanceRound(session);
        var observer = session.players().get(1).id();
        var frozen = CorePublicNightHistory.coroner(session, observer);
        var request = ObservationRequest.modifiable(observer, InformationSubject.none(), ObservationType.CUSTOM,
            InformationValue.yesNo(false), InformationRecipientPolicy.ALIVE_ONLY, frozen);
        var early = frozen.prepare(session, request, null);
        assertEquals(List.of(InformationValue.yesNo(false)), early.values());

        var imp = session.players().getFirst().id();
        session.ledger().death(new FactContext(1, MatchPhase.NIGHT_RESOLUTION, 5), new DeathRecord(session.players().get(2).id(),
            DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION,
            List.of(new DeathSource(imp, "imp_kill", AttackKind.DEMON_NIGHT_KILL, Team.BAD, RoleArchetype.INSTIGATOR))));

        var later = frozen.prepare(session, request.withPreparedDomain(early), early);
        assertSame(early, later);
        assertNotEquals(early.values(), CorePublicNightHistory.coroner(session, observer).candidates(session, request));
    }
}
