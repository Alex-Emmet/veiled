package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;
import net.methanium.veiled.game.mechanics.action.effect.memory.AbilityMemoryEffect;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;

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

        SessionTestAccess.advanceRound(session);

        TargetSpec chargedSpec = targetSpec(session, po, ability);
        assertEquals(3, chargedSpec.minimumPlayers());
        assertEquals(3, chargedSpec.maximumPlayers());

        ResolutionAccumulator kill = resolve(session, po.id(), ability,
            session.players().subList(1, 4).stream().map(GamePlayer::id).toList());
        assertEquals(3, kill.lethalAttempts().size());
        assertTrue(ability.memory().get(CoreMemoryKeys.PO_CHARGE_ROUND).isEmpty());
    }

    @Test
    void queryingPoTargetSpecDoesNotMutateCharge() {
        GameSession session = configuredSession();
        var po = session.players().getFirst();
        AbilityInstance ability = po.abilities().getFirst();
        ability.memory().set(CoreMemoryKeys.PO_CHARGE_ROUND, session.round() - 2);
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
        SessionTestAccess.advanceRound(session);
        SessionTestAccess.advanceRound(session);

        TargetSpec spec = targetSpec(session, po, ability);
        assertEquals(0, spec.minimumPlayers());
        assertEquals(1, spec.maximumPlayers());
        assertTrue(ability.memory().get(CoreMemoryKeys.PO_CHARGE_ROUND).isPresent());

        ResolutionAccumulator attack = resolve(session, po.id(), ability, List.of(session.players().get(1).id()));
        assertEquals(1, attack.lethalAttempts().size());
        assertTrue(ability.memory().get(CoreMemoryKeys.PO_CHARGE_ROUND).isEmpty());
    }

    private GameSession configuredSession() {
        GameSession session = TestSessionFactory.create(4);
        var po = session.players().getFirst();
        PlayerTestAccess.setRole(po, new RoleInstance(RoleRegistry.get("po")));
        for (var player : session.players().subList(1, 4)) {
            PlayerTestAccess.setRole(player, new RoleInstance(RoleRegistry.get("washerwoman")));
        }
        PlayerTestAccess.addAbility(po, new AbilityInstance(AbilityRegistry.get("po_kill")));
        return session;
    }

    private ResolutionAccumulator resolve(GameSession session, UUID actor, AbilityInstance ability,
            List<UUID> targets) {
        var intent = new AbilityIntent(actor, ability.instanceId(), new AbilityTarget.PlayerListTarget(targets));
        var effects = new ResolutionAccumulator();
        assertTrue(ability.definition().effect().resolve(new ResolutionContext(session, ability, null, net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(session.player(actor))), intent, effects));
        for (AbilityMemoryEffect effect : effects.abilityMemoryEffects()) {
            switch (effect) {
                case AbilityMemoryEffect.Set<?> set -> applyChargeMemory(ability, set);
                case AbilityMemoryEffect.Remove remove -> ability.memory().remove(remove.key());
            }
        }
        return effects;
    }

    private void applyChargeMemory(AbilityInstance ability, AbilityMemoryEffect.Set<?> effect) {
        if (effect.key() == CoreMemoryKeys.PO_CHARGE_ROUND) {
            ability.memory().set(CoreMemoryKeys.PO_CHARGE_ROUND, (Integer) effect.value());
        }
    }

    private TargetSpec targetSpec(GameSession session, GamePlayer po, AbilityInstance ability) {
        return ability.definition().effectiveTargetSpec(new TargetSpecContext(session, po, ability));
    }

    private Integer chargeRound(AbilityInstance ability) {
        return ability.memory().get(CoreMemoryKeys.PO_CHARGE_ROUND).orElseThrow();
    }
}
