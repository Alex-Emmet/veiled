package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.action.AbilityMemoryEffect;
import net.methanium.veiled.game.production.ProductionMemoryKeys;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;

class PoTest {
    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void chargeAppliesOnlyOnFollowingNight() {
        GameSession session = configuredSession();
        var po = session.players().getFirst();
        AbilityInstance ability = po.abilities().getFirst();

        resolve(session, po.id(), ability, List.of());

        assertEquals(session.round(), chargeRound(ability));
        assertEquals(0, targetSpec(session, po, ability).minimumPlayers());
        assertEquals(1, targetSpec(session, po, ability).maximumPlayers());

        session.advanceRound();

        TargetSpec chargedSpec = targetSpec(session, po, ability);
        assertEquals(3, chargedSpec.minimumPlayers());
        assertEquals(3, chargedSpec.maximumPlayers());

        ResolutionAccumulator kill = resolve(session, po.id(), ability,
            session.players().subList(1, 4).stream().map(GamePlayer::id).toList());
        assertEquals(3, kill.lethalAttempts().size());
        assertTrue(ability.memory().get(ProductionMemoryKeys.PO_CHARGE_ROUND).isEmpty());
    }

    @Test
    void queryingPoTargetSpecDoesNotMutateCharge() {
        GameSession session = configuredSession();
        var po = session.players().getFirst();
        AbilityInstance ability = po.abilities().getFirst();
        ability.memory().set(ProductionMemoryKeys.PO_CHARGE_ROUND, session.round() - 2);
        Integer before = chargeRound(ability);

        targetSpec(session, po, ability);
        targetSpec(session, po, ability);

        assertEquals(before, chargeRound(ability));
    }

    @Test
    void unusedChargeExpiresAfterFollowingNight() {
        GameSession session = configuredSession();
        var po = session.players().getFirst();
        AbilityInstance ability = po.abilities().getFirst();
        resolve(session, po.id(), ability, List.of());
        session.advanceRound();
        session.advanceRound();

        TargetSpec spec = targetSpec(session, po, ability);
        assertEquals(0, spec.minimumPlayers());
        assertEquals(1, spec.maximumPlayers());
        assertTrue(ability.memory().get(ProductionMemoryKeys.PO_CHARGE_ROUND).isPresent());

        ResolutionAccumulator attack = resolve(session, po.id(), ability, List.of(session.players().get(1).id()));
        assertEquals(1, attack.lethalAttempts().size());
        assertTrue(ability.memory().get(ProductionMemoryKeys.PO_CHARGE_ROUND).isEmpty());
    }

    private GameSession configuredSession() {
        GameSession session = TestSessionFactory.create(4);
        var po = session.players().getFirst();
        po.setRole(new RoleInstance(RoleRegistry.get("po")));
        for (var player : session.players().subList(1, 4)) {
            player.setRole(new RoleInstance(RoleRegistry.get("washerwoman")));
        }
        po.abilities().add(new AbilityInstance(AbilityRegistry.get("po_kill")));
        return session;
    }

    private ResolutionAccumulator resolve(GameSession session, UUID actor, AbilityInstance ability,
            List<UUID> targets) {
        var intent = new AbilityIntent(actor, ability.instanceId(), new AbilityTarget.PlayerListTarget(targets));
        var effects = new ResolutionAccumulator();
        assertTrue(ability.definition().effect().resolve(new ResolutionContext(session, ability, null), intent, effects));
        for (AbilityMemoryEffect effect : effects.abilityMemoryEffects()) {
            switch (effect) {
                case AbilityMemoryEffect.Set<?> set -> applyChargeMemory(ability, set);
                case AbilityMemoryEffect.Remove remove -> ability.memory().remove(remove.key());
            }
        }
        return effects;
    }

    private void applyChargeMemory(AbilityInstance ability, AbilityMemoryEffect.Set<?> effect) {
        if (effect.key() == ProductionMemoryKeys.PO_CHARGE_ROUND) {
            ability.memory().set(ProductionMemoryKeys.PO_CHARGE_ROUND, (Integer) effect.value());
        }
    }

    private TargetSpec targetSpec(GameSession session, GamePlayer po, AbilityInstance ability) {
        return ability.definition().effectiveTargetSpec(new TargetSpecContext(session, po, ability));
    }

    private Integer chargeRound(AbilityInstance ability) {
        return ability.memory().get(ProductionMemoryKeys.PO_CHARGE_ROUND).orElseThrow();
    }
}
