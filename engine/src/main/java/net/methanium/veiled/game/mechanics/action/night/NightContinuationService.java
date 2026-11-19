package net.methanium.veiled.game.mechanics.action.night;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecValidator;

import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;

import java.util.*;
import net.methanium.veiled.game.mechanics.prompt.*;

/** Acquired choices enter future resolver batches, never the immediate prompt effect path. */
public final class NightContinuationService {
    private record Request(UUID player, int generation, long lifeRevision, CollectiveNightActionService.LockedHydraDecision hydra) {}
    private final GameSession session;
    private final NightResolver resolver;
    private final List<Request> requests = new ArrayList<>();
    private final Map<UUID, Request> offered = new HashMap<>();
    public NightContinuationService(GameSession session, NightResolver resolver) { this.session = session; this.resolver = resolver; }
    public void request(UUID player, int generation) {
        if (session.phase() == MatchPhase.NIGHT_RESOLUTION) requests.add(new Request(player, generation, session.player(player).lifeRevision(), null));
    }

    public void requestHydra(UUID player, int generation, CollectiveNightActionService.LockedHydraDecision before) {
        if (session.phase() == MatchPhase.NIGHT_RESOLUTION) requests.add(new Request(player, generation, session.player(player).lifeRevision(), before));
    }

    public List<PendingAbilityPrompt> takeReadyPromptBatch() {
        var result = new ArrayList<PendingAbilityPrompt>();
        for (var request : List.copyOf(requests)) {
            requests.remove(request);
            var player = session.player(request.player());
            if (!player.alive() || player.roleGeneration() != request.generation() || player.lifeRevision() != request.lifeRevision()) continue;
            if (request.hydra() != null) {
                if (!resolver.future(ResolutionStep.PROTECTION_AND_LETHAL)) continue;
                var ability = player.abilities().stream().filter(value -> value.definition().id().equals("hydra_resolve")).findFirst().orElseThrow();
                var id = UUID.randomUUID();
                offered.put(id, request);
                result.add(new PendingAbilityPrompt(id, player.id(), ability.instanceId(), null,
                    CollectiveNightActionService.HYDRA_TARGETS, PromptVisibility.PRIVATE,
                    TickMath.deadline(session.currentTick(), session.config().triggeredPromptTimeoutTicks()), player.roleGeneration(), PromptRoute.HYDRA_HOLDER_HANDOFF));
            }
            resolver.captureAcquiredAutomatic(player.id());
            for (var ability : player.abilities()) {
                var definition = ability.definition();
                if (definition.actionWindow() != ActionWindow.NIGHT) continue;
                if (!resolver.future(definition.resolutionStep())) {
                    session.audit("continuation_deferred", player.id() + ":" + definition.id());
                    continue;
                }
                if (!ability.hasUses() || !definition.availabilityRule().available(new AbilityAvailabilityContext(session, player, ability, null))) {
                    session.audit("continuation_unavailable", player.id() + ":" + definition.id());
                    continue;
                }
                var spec = definition.effectiveTargetSpec(new TargetSpecContext(session, player, ability));
                if (!AbilityTargetValidator.hasLegalTarget(session, player, ability, spec)) {
                    session.audit("continuation_impossible", player.id() + ":" + definition.id());
                    continue;
                }
                var id = UUID.randomUUID();
                offered.put(id, request);
                session.audit("continuation_offered", player.id() + ":" + definition.id());
                result.add(new PendingAbilityPrompt(id, player.id(), ability.instanceId(), null, spec,
                    PromptVisibility.PRIVATE, TickMath.deadline(session.currentTick(), session.config().triggeredPromptTimeoutTicks()),
                    player.roleGeneration(), PromptRoute.QUEUE_NIGHT_ACTION));
            }
        }
        return List.copyOf(result);
    }

    public void accept(PendingAbilityPrompt prompt, PromptAnswer answer) {
        var request = offered.remove(prompt.promptId());
        if (request == null) return;
        var player = session.player(request.player());
        if (!player.alive() || player.roleGeneration() != request.generation() || player.lifeRevision() != request.lifeRevision()) return;
        var ability = session.findAbility(player, prompt.abilityInstance());
        if (!resolver.future(ability.definition().resolutionStep())) return;
        if (prompt.route() == PromptRoute.HYDRA_HOLDER_HANDOFF) {
            var target = answer instanceof PromptAnswer.Target selected ? selected.value() : null;
            if (target != null && !TargetSpecValidator.valid(session, player, CollectiveNightActionService.HYDRA_TARGETS, target))
                throw new IllegalArgumentException("Invalid Hydra handoff target");
            session.collectiveNightActions().handoff(request.hydra(), player.id(), target);
            resolver.captureAcquiredAutomatic(player.id());
            return;
        }
        if (answer instanceof PromptAnswer.Skipped) {
            session.ledger().abilityDecision(session.factContext(), new net.methanium.veiled.game.history.action.AbilityDecisionRecord(
                player.id(), ability.instanceId(), ability.definition().id(),
                net.methanium.veiled.game.history.action.AbilityDecisionRecord.DecisionKind.PASSED, null, ability.definition().trigger()));
            session.audit("continuation_skipped", player.id() + ":" + ability.definition().id());
            return;
        }
        var target = ((PromptAnswer.Target) answer).value();
        if (!ability.hasUses() || !ability.definition().availabilityRule().available(new AbilityAvailabilityContext(session, player, ability, null))
                || !AbilityTargetValidator.valid(session, player, ability, prompt.targetSpec(), target))
            throw new IllegalArgumentException("Invalid continuation choice");
        var action = session.actions().commitContinuationSelection(player, ability, target, prompt.promptId());
        resolver.enqueueContinuation(action);
    }

    public void clear() { requests.clear(); offered.clear(); }
}
