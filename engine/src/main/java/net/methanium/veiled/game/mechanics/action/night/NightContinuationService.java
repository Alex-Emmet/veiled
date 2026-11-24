package net.methanium.veiled.game.mechanics.action.night;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.TargetFeasibility;
import net.methanium.veiled.game.mechanics.ability.target.TargetSearchInputs;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.participant.player.GamePlayer;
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

    private record Offer(Request request, AbilityInstance ability, TargetSpec spec, PromptRoute route) {}
    private PromptBatch preparation;

    public boolean preparingPrompts() { return preparation != null; }

    // Returns null while the ordered batch needs another work slice.
    public List<PendingAbilityPrompt> advancePromptBatch(ResolutionWorkBudget budget) {
        if (requests.isEmpty()) return List.of();
        if (preparation == null || !preparation.current()) {
            if (preparation != null) preparation.cancel();
            preparation = new PromptBatch();
        }
        if (!preparation.advance(budget)) return null;

        var batch = preparation;
        preparation = null;
        requests.clear();
        for (var request : batch.automatic) resolver.captureAcquiredAutomatic(request.player());
        var result = new ArrayList<PendingAbilityPrompt>();
        for (var offer : batch.offers) {
            var request = offer.request();
            var id = UUID.randomUUID();
            offered.put(id, request);
            session.audit("continuation_offered", request.player() + ":" + offer.ability().definition().id());
            result.add(new PendingAbilityPrompt(id, request.player(), offer.ability().instanceId(), null, offer.spec(),
                PromptVisibility.PRIVATE, TickMath.deadline(session.currentTick(), session.config().triggeredPromptTimeoutTicks()),
                request.generation(), offer.route()));
        }
        return List.copyOf(result);
    }

    private final class PromptBatch {
        private final TargetSearchInputs inputs = new TargetSearchInputs(session);
        private final int requestCount = requests.size();
        private final List<Offer> offers = new ArrayList<>();
        private final List<Request> automatic = new ArrayList<>();
        private int index;
        private GamePlayer player;
        private Iterator<AbilityInstance> abilities;
        private TargetFeasibility feasibility;
        private Offer checking;

        boolean current() { return inputs.matches(session) && requests.size() == requestCount; }

        boolean advance(ResolutionWorkBudget budget) {
            while (index < requestCount) {
                var request = requests.get(index);
                if (abilities == null) {
                    if (!budget.trySpend()) return false;
                    if (!begin(request)) {
                        index++;
                        continue;
                    }
                }

                if (feasibility != null) {
                    var status = feasibility.advance(budget);
                    if (status == TargetFeasibility.State.PENDING) return false;
                    if (status == TargetFeasibility.State.YES) offers.add(checking);
                    else session.audit("continuation_impossible", player.id() + ":" + checking.ability().definition().id());
                    feasibility = null;
                    checking = null;
                }

                if (!abilities.hasNext()) {
                    abilities = null;
                    index++;
                    continue;
                }
                if (!budget.trySpend()) return false;
                beginAbility(request, abilities.next());
            }
            return true;
        }

        private boolean begin(Request request) {
            player = session.player(request.player());
            if (!player.alive() || player.roleGeneration() != request.generation() || player.lifeRevision() != request.lifeRevision()) return false;
            if (request.hydra() != null) {
                if (!resolver.future(ResolutionStep.PROTECTION_AND_LETHAL)) return false;
                var hydra = player.abilities().stream().filter(value -> value.definition().id().equals("hydra_resolve")).findFirst().orElseThrow();
                offers.add(new Offer(request, hydra, CollectiveNightActionService.HYDRA_TARGETS, PromptRoute.HYDRA_HOLDER_HANDOFF));
            }
            automatic.add(request);
            abilities = List.copyOf(player.abilities()).iterator();
            return true;
        }

        private void beginAbility(Request request, AbilityInstance ability) {
            var definition = ability.definition();
            if (definition.actionWindow() != ActionWindow.NIGHT) return;
            if (!resolver.future(definition.resolutionStep())) {
                session.audit("continuation_deferred", player.id() + ":" + definition.id());
                return;
            }
            if (!ability.hasUses() || !definition.availabilityRule().available(new AbilityAvailabilityContext(session, player, ability, null))) {
                session.audit("continuation_unavailable", player.id() + ":" + definition.id());
                return;
            }
            var spec = definition.effectiveTargetSpec(new TargetSpecContext(session, player, ability));
            checking = new Offer(request, ability, spec, PromptRoute.QUEUE_NIGHT_ACTION);
            feasibility = AbilityTargetValidator.beginFeasibility(session, player, ability, spec);
        }

        void cancel() {
            if (feasibility != null) feasibility.cancel();
        }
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

    public void clear() {
        if (preparation != null) preparation.cancel();
        preparation = null;
        requests.clear();
        offered.clear();
    }
}
