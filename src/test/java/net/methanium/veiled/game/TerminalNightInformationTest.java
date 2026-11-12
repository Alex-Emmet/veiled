package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.*;

import net.methanium.veiled.game.ability.AbilityTarget;
import org.junit.jupiter.api.Test;

class TerminalNightInformationTest {
    @Test
    void terminalNightDeliversEligibleFortuneTellerReading() {
        var session = ExpandedRoleTestSupport.session("fortune_teller", "imp", "chef", "monk");
        var teller = session.players().get(0);
        var demon = session.players().get(1);
        session.beginLaterNightForTesting(0);

        var reading = ability(teller, "fortune_teller_info");
        var kill = ability(demon, "imp_kill");
        var pair = new AbilityTarget.PlayerListTarget(
            java.util.List.of(session.players().get(1).id(), session.players().get(2).id()));
        session.actions().select(teller.id(), reading.instanceId(), pair);
        session.actions().select(demon.id(), kill.instanceId(),
            new AbilityTarget.PlayerTarget(session.players().get(2).id()));
        session.actions().forceResolveNightDecisions();
        session.nightResponses().forceConfirmAll("test_terminal_night");

        for (int tick = 1; tick <= 20 && session.outcome() == null; tick++) session.tick(tick);

        assertNotNull(session.outcome());
        assertEquals(1, teller.knowledge().entries().size());
        assertEquals("fortune_teller_info", teller.knowledge().entries().getFirst().source());
        var decision = session.ledger().abilityDecisions().stream()
            .filter(value -> value.abilityInstanceId().equals(reading.instanceId())).findFirst().orElseThrow();
        var delivery = session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(net.methanium.veiled.game.history.ObservationDeliveryRecord.class::isInstance)
            .map(net.methanium.veiled.game.history.ObservationDeliveryRecord.class::cast)
            .filter(value -> value.observation().observer().equals(teller.id())).findFirst().orElseThrow();
        assertEquals(decision.executionId(), delivery.executionId());
        assertTrue(delivery.terminal());
        assertTrue(delivery.generationFactId() > 0);
        assertEquals(teller.knowledge().entries().getFirst().value(), delivery.observation().deliveredValue());
    }

    private static net.methanium.veiled.game.ability.AbilityInstance ability(
            net.methanium.veiled.game.player.GamePlayer player, String abilityId) {
        return player.abilities().stream().filter(instance -> instance.definition().id().equals(abilityId))
            .findFirst().orElseThrow();
    }
}
