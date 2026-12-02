package net.methanium.veiled.game.mechanics.action.intent;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;

import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;

/** Provenance captured when input is accepted, before any selection effects. */
public record NightSelection(UUID selectionId, AbilityIntent intent, AbilityInstance ability,
        int nightCycle, int roleGeneration, long lifeRevision, TargetSpec targetSpec) {
    public boolean eligible(GameSession session) {
        return net.methanium.veiled.game.mechanics.action.eligibility.ActionAdmissionEligibility.allowed(session, this);
    }

    public LockedNightAction lock(GameSession session) {
        return new LockedNightAction(intent.actorId(), ability, intent, null, nightCycle, nightCycle,
            roleGeneration, session.ledger().latestFactId(), targetSpec, this,
            new net.methanium.veiled.game.mechanics.death.life.LifeBoundary(intent.actorId(), lifeRevision));
    }
}
