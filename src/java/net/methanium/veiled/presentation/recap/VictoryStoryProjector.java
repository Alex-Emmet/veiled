package net.methanium.veiled.presentation.recap;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.mechanics.win.model.WinClaim;
import net.methanium.veiled.game.mechanics.win.model.WinDecision;
import net.methanium.veiled.presentation.recap.model.RecapMessage;
import net.methanium.veiled.presentation.recap.model.RecapSubtitle;
import net.methanium.veiled.presentation.recap.model.VictoryStory;
import net.methanium.veiled.presentation.recap.model.ResultContribution;
import net.methanium.veiled.presentation.recap.model.ResultEdge;
import net.methanium.veiled.presentation.recap.model.VictoryTitlePlan;
import net.methanium.veiled.game.history.role.SuccessionRecord;
import net.methanium.veiled.game.history.role.PairedRoleTransitionRecord;
import net.methanium.veiled.game.history.role.HistoricalIdentity;

public final class VictoryStoryProjector {
    private record ClaimKey(String rule, java.util.UUID owner, int generation) {}
    private static List<WinClaim> selectedClaims(WinDecision decision) {
        var claims = new java.util.LinkedHashMap<ClaimKey, WinClaim>();
        for (var claim : decision.decisiveClaims()) claims.putIfAbsent(new ClaimKey(claim.ruleId(), claim.owner(),
            claim.ownerIdentity() == null ? -1 : claim.ownerIdentity().roleGeneration()), claim);
        return List.copyOf(claims.values());
    }
    private static final Set<String> OWNER_SUBTITLES = Set.of("mayor_no_execution", "trap_maker_attacked",
        "saint_executed", "goblin_execution", "good_twin_executed", "general_deadline",
        "hitman_contract_complete", "plaguebearer_infection");
    private static final Set<String> ENDINGS = Set.of("standard_good_no_instigator", "standard_bad_final_three",
        "mayor_no_execution", "trap_maker_attacked", "saint_executed", "heretic_execution", "goblin_execution",
        "fearmonger_execution", "prosecutor_execution", "martyr_executed", "demagogue_executions",
        "turncoat_execution", "klutz_chose_evil", "mastermind_execution", "good_twin_executed",
        "general_deadline", "hitman_contract_complete", "hunter_trophies", "devourer_threshold", "plaguebearer_infection");

    public VictoryStory project(WinDecision decision, long outcomeFactId) {
        if (decision == null) return new VictoryStory(RecapMessage.of("result.veiled.winning.aborted"), List.of(), List.of());
        List<WinClaim> selected = selectedClaims(decision);
        List<String> ids = selected.stream().map(WinClaim::ruleId).distinct().toList();
        List<RecapMessage> titles = ids.stream().map(id -> RecapMessage.of(endingKey(id, "title"))).toList();
        RecapMessage title = titles.size() == 1 ? titles.getFirst()
            : RecapMessage.of("result.veiled.chain.joint_decision", new RecapMessage.Sequence(titles));
        List<RecapSubtitle> subtitles = selected.stream().map(claim -> subtitle(claim, outcomeFactId))
            .filter(java.util.Objects::nonNull).toList();
        var contributions = new java.util.ArrayList<ResultContribution>();
        var edges = new java.util.ArrayList<ResultEdge>();
        for (int i = 0; i < selected.size(); i++) {
            contributions.add(new ResultContribution(-1L - i, selected.get(i).ruleId(),
                ResultContribution.Kind.DECISIVE_CLAIM, null, List.of(),
                outcomeFactId > 0 ? List.of(outcomeFactId) : List.of()));
            if (i > 0) edges.add(new ResultEdge(-1, -1L - i, ResultEdge.Relationship.JOINTLY_DECIDED));
        }
        return new VictoryStory(title, subtitles, ids, contributions, edges,
            new VictoryTitlePlan("", List.of(), ids, outcomeFactId > 0 ? List.of(outcomeFactId) : List.of()));
    }

    public VictoryStory project(WinDecision decision, long outcomeFactId, RecapFactIndex facts,
            long outcomeEvaluatedAfterFactId) {
        VictoryStory base = project(decision, outcomeFactId);
        if (decision == null) return base;
        var selectedClaims = selectedClaims(decision);
        var candidates = new java.util.ArrayList<ResultContribution>();
        for (var fact : facts.facts()) {
            if (fact.id() > outcomeEvaluatedAfterFactId) continue;
            if (fact.value() instanceof SuccessionRecord succession) {
                String id = switch (succession.source()) {
                    case SuccessionRecord.PotentialManRedirection ignored -> "redirected_succession";
                    case SuccessionRecord.Ability ability -> switch (ability.id()) {
                        case "scarlet_woman_change" -> "scarlet_succession";
                        case "imp_succession" -> "imp_succession";
                        case "greater_imp_succession" -> "greater_imp_succession";
                        case "hydra_execution_succession" -> "hydra_succession";
                        case "fang_gu_kill" -> "fang_gu_jump";
                        default -> null;
                    };
                };
                if (id != null) {
                    var evidence = new java.util.ArrayList<>(succession.evidenceFactIds());
                    evidence.add(fact.id());
                    candidates.add(new ResultContribution(fact.id(), id, ResultContribution.Kind.SUCCESSION,
                        succession.predecessor(), List.of(succession.successorBefore(), succession.successorAfter()), evidence));
                }
            } else if (fact.value() instanceof PairedRoleTransitionRecord pair
                    && pair.sourceAbilityId().equals("snake_charmer_choose")) {
                var evidence = new java.util.ArrayList<>(pair.roleChangeFactIds());
                evidence.add(fact.id());
                candidates.add(new ResultContribution(fact.id(), "snake_charm", ResultContribution.Kind.TRANSFER,
                    pair.secondBefore(), List.of(pair.firstBefore(), pair.firstAfter(), pair.secondAfter()), evidence));
            }
        }
        var endingSubtitles = new java.util.ArrayList<RecapSubtitle>();
        for (var claim : selectedClaims) {
            var evidence = facts.claimEvidence(claim, outcomeEvaluatedAfterFactId);
            RecapSubtitle selected = null;
            // Ambiguous evidence must not join unrelated episodes by player UUID.
            if (evidence.size() == 1) {
                var fact = evidence.getFirst();
                var message = detailedSubtitle(claim, fact.value());
                if (message != null) {
                    var support = new java.util.ArrayList<>(fact.value().supportingFactIds()); support.add(fact.id());
                    selected = new RecapSubtitle(message, support.stream().distinct().toList());
                }
            } else if (evidence.isEmpty() && claim.ruleId().equals("martyr_executed") && claim.owner() != null) {
                var execution = facts.executions(claim.owner()).stream().filter(fact -> fact.id() <= outcomeEvaluatedAfterFactId
                    && fact.value().died() && fact.value().executedRole() != null && fact.value().executedRole().roleId().equals("martyr"))
                    .reduce((first, second) -> second).orElse(null);
                if (execution != null) selected = new RecapSubtitle(RecapMessage.of(endingKey(claim.ruleId(), "subtitle"),
                    new RecapMessage.Player(claim.owner()), new RecapMessage.Number(execution.value().round())), List.of(execution.id()));
            }
            endingSubtitles.add(selected == null ? subtitle(claim, outcomeFactId) : selected);
        }
        var selectedLineage = new java.util.TreeMap<Long, ResultContribution>();
        var decidingHistory = new java.util.HashSet<Long>();
        for (var claim : selectedClaims) if (claim.owner() != null) {
            var identity = claim.ownerIdentity();
            for (var event : lineage(claim.owner(), identity == null ? -1 : identity.roleGeneration(),
                    identity == null ? claim.ownerRoleId() : identity.actualRoleId(), outcomeEvaluatedAfterFactId, candidates, facts))
                selectedLineage.put(event.eventId(), event);
        }
        boolean ordinaryGood = decision.decisiveClaims().stream().anyMatch(claim -> claim.ruleId().equals("standard_good_no_instigator"));
        if (ordinaryGood) {
            var deaths = facts.facts().stream().filter(fact -> fact.id() <= outcomeEvaluatedAfterFactId
                && fact.value() instanceof net.methanium.veiled.game.mechanics.death.model.DeathRecord death && death.victimRole() != null
                && death.victimRole().archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR).toList();
            if (!deaths.isEmpty()) {
                long finalBatch = ((net.methanium.veiled.game.mechanics.death.model.DeathRecord) deaths.getLast().value()).batchId();
                for (var fact : deaths) {
                    var death = (net.methanium.veiled.game.mechanics.death.model.DeathRecord) fact.value();
                    if (death.batchId() == finalBatch) {
                        decidingHistory.add(fact.id());
                        for (var event : lineage(death.victim(), -1, death.victimRole().roleId(), fact.id(), candidates, facts)) selectedLineage.put(event.eventId(), event);
                    }
                }
            }
        } else {
            var outcome = facts.fact(outcomeFactId).map(net.methanium.veiled.game.history.RecordedFact::value)
                .filter(net.methanium.veiled.game.history.outcome.MatchOutcomeRecord.class::isInstance)
                .map(net.methanium.veiled.game.history.outcome.MatchOutcomeRecord.class::cast).orElse(null);
            if (outcome != null) for (var player : outcome.players()) {
                if (!player.alive() || player.actualRole().archetype() != net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR) continue;
                var trail = lineage(player.player(), -1, player.actualRole().roleId(), outcomeEvaluatedAfterFactId, candidates, facts);
                for (var event : trail) selectedLineage.put(event.eventId(), event);
            }
        }
        // A continuation's execution batch connects dead holders to the ending,
        // even when no Instigator survives in the final snapshot.
        for (var activation : facts.suppressions()) {
            var suppression = activation.value();
            if (activation.id() > outcomeEvaluatedAfterFactId || suppression.state() != net.methanium.veiled.game.history.outcome.WinSuppressionRecord.State.ACTIVATED
                    || suppression.executionBatchId() == null || !suppression.roleId().equals("mastermind")) continue;
            for (var deathFact : facts.deaths(suppression.executionBatchId())) {
                var death = deathFact.value();
                if (deathFact.id() > activation.id() || death.victimRole() == null
                        || death.victimRole().archetype() != net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR) continue;
                decidingHistory.add(activation.id()); decidingHistory.add(deathFact.id());
                for (var event : lineage(death.victim(), -1, death.victimRole().roleId(), deathFact.id(), candidates, facts))
                    selectedLineage.put(event.eventId(), event);
            }
        }
        var lineage = new java.util.ArrayList<>(selectedLineage.values());
        var edges = new java.util.ArrayList<ResultEdge>();
        record Holder(java.util.UUID player, int generation) {}
        var priorHolders = new java.util.HashMap<Holder, Long>();
        for (var event : lineage) {
            var prior = priorHolders.get(new Holder(event.actor().player(), event.actor().roleGeneration()));
            if (prior != null) edges.add(new ResultEdge(prior, event.eventId(), ResultEdge.Relationship.PRESERVED_LINEAGE));
            var after = event.subjects().get(1);
            priorHolders.put(new Holder(after.player(), after.roleGeneration()), event.eventId());
        }
        var contributions = new java.util.ArrayList<>(lineage);
        var blockerSubtitles = new java.util.ArrayList<RecapSubtitle>();
        int terminalRound = facts.fact(outcomeFactId).map(fact -> fact.context().round()).orElse(-1);
        boolean mayor = decision.decisiveClaims().stream().anyMatch(claim -> claim.ruleId().equals("mayor_no_execution"));
        if (mayor) for (var fact : facts.facts()) {
            if (fact.id() > outcomeEvaluatedAfterFactId || fact.context().round() != terminalRound) continue;
            if (fact.value() instanceof net.methanium.veiled.game.mechanics.death.model.ExecutionProtectionPrevented prevented
                    && prevented.ruleId().equals("pardoner_choose")) {
                String id = prevented.victimIdentity() != null && prevented.victimIdentity().functionalRoleId().equals("saint")
                    ? "execution_pardon.blocked_saint" : "execution_pardon";
                contributions.add(new ResultContribution(fact.id(), "execution_pardon", ResultContribution.Kind.EXECUTION_PREVENTED,
                    prevented.sourceIdentity(), prevented.victimIdentity() == null ? List.of() : List.of(prevented.victimIdentity()), List.of(fact.id())));
                blockerSubtitles.add(new RecapSubtitle(RecapMessage.of("result.veiled.modifier." + id + ".subtitle",
                    new RecapMessage.Player(prevented.source()), new RecapMessage.Player(prevented.victim())), List.of(fact.id())));
            } else if (fact.value() instanceof net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.BoardVeto veto) {
                contributions.add(new ResultContribution(fact.id(), "execution_veto", ResultContribution.Kind.EXECUTION_PREVENTED,
                    veto.sourceIdentity(), veto.targetIdentity() == null ? List.of() : List.of(veto.targetIdentity()), List.of(fact.id())));
                blockerSubtitles.add(new RecapSubtitle(RecapMessage.of("result.veiled.modifier.execution_veto.subtitle",
                    new RecapMessage.Player(veto.councillor()), new RecapMessage.Player(veto.target())), List.of(fact.id())));
            }
        }
        var headlineBlockers = new java.util.HashSet<net.methanium.veiled.game.mechanics.win.rules.WinBlocker>();
        record BlockedClaim(net.methanium.veiled.game.mechanics.win.rules.WinBlocker blocker, WinClaim claim) {}
        var withdrawals = new java.util.HashMap<BlockedClaim, Long>();
        for (var fact : facts.facts()) if (fact.id() <= outcomeEvaluatedAfterFactId
                && fact.value() instanceof net.methanium.veiled.game.mechanics.win.model.WinTraceFact trace
                && trace.kind() == net.methanium.veiled.game.mechanics.win.model.WinTraceFact.Kind.CLAIM_WITHDRAWN)
            withdrawals.put(new BlockedClaim(trace.blocker(), trace.claim()), fact.id());
        for (var fact : facts.facts()) {
            if (fact.id() > outcomeEvaluatedAfterFactId || !(fact.value() instanceof net.methanium.veiled.game.mechanics.win.model.WinTraceFact trace)
                    || trace.blocker().owner() == null) continue;
            if (trace.kind() == net.methanium.veiled.game.mechanics.win.model.WinTraceFact.Kind.RELEASED && trace.claim() == null)
                headlineBlockers.remove(trace.blocker());
            if (trace.claim() == null) continue;
            long withdrawnAfter = withdrawals.getOrDefault(new BlockedClaim(trace.blocker(), trace.claim()), 0L);
            boolean connected = decision.decisiveClaims().stream().anyMatch(claim -> claim.ruleId().equals(trace.claim().ruleId())
                || claim.owner() != null && (claim.owner().equals(trace.claim().owner()) || claim.owner().equals(trace.blocker().owner())))
                || lineage.stream().anyMatch(event -> java.util.Objects.equals(event.actor(), trace.claim().ownerIdentity())
                    || event.subjects().contains(trace.claim().ownerIdentity()));
            if (withdrawnAfter > fact.id() && !connected) continue;
            boolean blocked = trace.kind() == net.methanium.veiled.game.mechanics.win.model.WinTraceFact.Kind.CLAIM_BLOCKED;
            boolean released = trace.kind() == net.methanium.veiled.game.mechanics.win.model.WinTraceFact.Kind.RELEASED;
            if (!blocked && !released) continue;
            var blocker = trace.blocker();
            String presentation = switch (blocker.functionalRoleId()) {
                case "mastermind" -> "mastermind_hold";
                case "mayor" -> "mayor_hold";
                case "evil_twin", "good_twin" -> "twin_bond";
                default -> "blocked_claim";
            };
            if (blocked && !headlineBlockers.add(blocker)) presentation = "blocked_claim";
            contributions.add(new ResultContribution(fact.id(), presentation,
                blocked ? ResultContribution.Kind.WIN_BLOCKED : ResultContribution.Kind.WIN_RELEASED,
                blocker.ownerIdentity(), trace.claim().ownerIdentity() == null ? List.of() : List.of(trace.claim().ownerIdentity()), List.of(fact.id())));
            blockerSubtitles.add(new RecapSubtitle(RecapMessage.of(blocked
                    ? "result.veiled.modifier.blocked_claim.subtitle" : "result.veiled.modifier.released_claim.subtitle",
                new RecapMessage.Player(blocker.owner()), new RecapMessage.Nested(RecapMessage.of(endingKey(trace.claim().ruleId(), "title")))), List.of(fact.id())));
            if (released) {
                for (var prior : contributions) if (prior.kind() == ResultContribution.Kind.WIN_BLOCKED
                        && prior.presentationId().equals(presentation) && java.util.Objects.equals(prior.actor(), blocker.ownerIdentity()))
                    edges.add(new ResultEdge(prior.eventId(), fact.id(), ResultEdge.Relationship.RELEASED));
            }
        }
        for (int i = 0; i < selectedClaims.size(); i++) {
            var claim = selectedClaims.get(i);
            long eventId = -1L - i;
            contributions.add(new ResultContribution(eventId, claim.ruleId(), ResultContribution.Kind.DECISIVE_CLAIM,
                claim.ownerIdentity(), List.of(), outcomeFactId > 0 ? List.of(outcomeFactId) : List.of()));
            if (!lineage.isEmpty()) edges.add(new ResultEdge(lineage.getLast().eventId(), eventId, ResultEdge.Relationship.PRECEDED));
            for (var contribution : contributions) if (contribution.eventId() > 0 && !lineage.contains(contribution))
                edges.add(new ResultEdge(contribution.eventId(), eventId, ResultEdge.Relationship.PRECEDED));
            if (i > 0) edges.add(new ResultEdge(-1, eventId, ResultEdge.Relationship.JOINTLY_DECIDED));
            var identity = claim.ownerIdentity();
            if (identity != null && identity.actualRoleId().equals("mummer") && !identity.functionalRoleId().equals("mummer")) {
                long borrowedId = -1_000L - i;
                contributions.add(new ResultContribution(borrowedId, "borrowed_rule", ResultContribution.Kind.OBJECTIVE_CHANGED,
                    identity, List.of(), outcomeFactId > 0 ? List.of(outcomeFactId) : List.of()));
                edges.add(new ResultEdge(borrowedId, eventId, ResultEdge.Relationship.ENABLED));
                blockerSubtitles.add(new RecapSubtitle(RecapMessage.of("result.veiled.modifier.borrowed_rule.ending.subtitle",
                    new RecapMessage.Player(identity.player()), new RecapMessage.Role(identity.functionalRoleId())),
                    outcomeFactId > 0 ? List.of(outcomeFactId) : List.of()));
            }
            if (claim.ruleId().equals("heretic_execution") || claim.ruleId().equals("klutz_chose_evil")) {
                for (var fact : facts.facts()) {
                    if (fact.id() > outcomeEvaluatedAfterFactId || !(fact.value() instanceof net.methanium.veiled.game.history.outcome.VictoryClaimEvidence evidence)
                            || !evidence.ruleId().equals(claim.ruleId()) || !java.util.Objects.equals(evidence.owner(), claim.owner())) continue;
                    for (long support : evidence.supportingFactIds()) {
                        var supporting = facts.fact(support).orElse(null);
                        if (supporting == null || !(supporting.value() instanceof net.methanium.veiled.game.history.information.RegistrationCheckRecord check)
                                || !check.resolution().changed() || contributions.stream().anyMatch(value -> value.eventId() == support)) continue;
                        var actual = check.resolution().actualIdentity(); var registered = check.resolution().registeredIdentity();
                        if (claim.ruleId().equals("heretic_execution") && actual.roleId().equals(registered.roleId())) continue;
                        if (claim.ruleId().equals("klutz_chose_evil") && (actual.team() == net.methanium.veiled.game.content.role.definition.Team.BAD
                                || registered.team() != net.methanium.veiled.game.content.role.definition.Team.BAD)) continue;
                        contributions.add(new ResultContribution(support, "decisive_registration", ResultContribution.Kind.REGISTRATION_USED,
                            claim.ownerIdentity(), List.of(), List.of(support)));
                        edges.add(new ResultEdge(support, eventId, ResultEdge.Relationship.CAUSED));
                        var subtitle = actual.roleId().equals(registered.roleId())
                            ? RecapMessage.of("result.veiled.modifier.decisive_registration.team.subtitle", new RecapMessage.Player(check.subject()),
                                new RecapMessage.TeamRef(registered.team()),
                                new RecapMessage.Player(claim.owner()))
                            : RecapMessage.of("result.veiled.modifier.decisive_registration.subtitle", new RecapMessage.Player(check.subject()),
                                new RecapMessage.Role(registered.roleId()), new RecapMessage.Player(claim.owner()));
                        blockerSubtitles.add(new RecapSubtitle(subtitle, List.of(support)));
                    }
                }
            }
        }
        var context = new ResultContextProjector().project(decision, facts, outcomeEvaluatedAfterFactId, contributions, endingSubtitles, decidingHistory);
        contributions.addAll(context.contributions()); blockerSubtitles.addAll(context.subtitles()); edges.addAll(context.edges());
        var subtitles = new java.util.ArrayList<RecapSubtitle>();
        for (var event : lineage) {
            var predecessor = event.actor();
            var successor = event.subjects().getFirst();
            RecapMessage message = switch (event.presentationId()) {
                case "scarlet_succession", "snake_charm" -> RecapMessage.of("result.veiled.modifier." + event.presentationId() + ".subtitle",
                    new RecapMessage.Player(successor.player()), new RecapMessage.Role(event.subjects().get(1).actualRoleId()),
                    new RecapMessage.Player(predecessor.player()));
                case "redirected_succession" -> {
                    var succession = (SuccessionRecord) facts.fact(event.eventId()).orElseThrow().value();
                    var source = (SuccessionRecord.PotentialManRedirection) succession.source();
                    var redirected = source.redirectedPlayer();
                    yield redirected == null
                        ? RecapMessage.of("result.veiled.modifier.redirected_succession.fallback.subtitle",
                            new RecapMessage.Player(predecessor.player()), new RecapMessage.Player(successor.player()))
                        : RecapMessage.of("result.veiled.modifier.redirected_succession.subtitle",
                            new RecapMessage.Player(redirected.player()), new RecapMessage.Player(predecessor.player()),
                            new RecapMessage.Player(successor.player()));
                }
                default -> RecapMessage.of("result.veiled.modifier." + event.presentationId() + ".subtitle",
                    new RecapMessage.Player(predecessor.player()), new RecapMessage.Player(successor.player()));
            };
            subtitles.add(new RecapSubtitle(message, event.evidenceFactIds()));
        }
        subtitles.addAll(blockerSubtitles);
        subtitles.sort(java.util.Comparator.comparingLong(value -> value.supportingFactIds().stream().mapToLong(Long::longValue).max().orElse(0)));
        subtitles.addAll(endingSubtitles);
        var modifierEvents = contributions.stream().filter(event -> event.kind() == ResultContribution.Kind.WIN_BLOCKED
            && !event.presentationId().equals("blocked_claim") || event.kind() == ResultContribution.Kind.EXECUTION_PREVENTED
            || event.kind() == ResultContribution.Kind.REGISTRATION_USED || event.kind() == ResultContribution.Kind.ACTION_DEFERRED
            || event.kind() == ResultContribution.Kind.OBJECTIVE_CHANGED).toList();
        var titleEvents = new java.util.ArrayList<>(lineage);
        titleEvents.addAll(modifierEvents);
        titleEvents.sort(java.util.Comparator.comparingLong(event -> event.eventId() < 0 ? outcomeFactId : event.eventId()));
        var phrases = new java.util.ArrayList<>(titleEvents.stream().map(event ->
            RecapMessage.of("result.veiled.modifier." + event.presentationId() + ".chain_after")).toList());
        var match = interactionMatch(decision, titleEvents, facts, outcomeEvaluatedAfterFactId);
        String template = match == null ? (base.endingRuleIds().size() > 1 ? "result.veiled.chain.sequence_joint" : "result.veiled.chain.sequence")
            : "result.veiled.interaction." + match.translationId() + ".title";
        RecapMessage title;
        var endingPhrases = base.endingRuleIds().stream().map(id -> RecapMessage.of(endingKey(id, "chain_subject"))).toList();
        RecapMessage endingPhrase = endingPhrases.size() == 1 ? endingPhrases.getFirst()
            : RecapMessage.of("result.veiled.value.list", new RecapMessage.Sequence(endingPhrases));
        if (match == null) title = phrases.isEmpty() ? base.title()
            : RecapMessage.of(template, new RecapMessage.Sequence(phrases), new RecapMessage.Nested(endingPhrase));
        else {
            var prefix = new java.util.ArrayList<RecapMessage>();
            for (int i = 0; i < titleEvents.size(); i++) if (!match.consumedEventIds().contains(titleEvents.get(i).eventId())) prefix.add(phrases.get(i));
            title = prefix.isEmpty() ? RecapMessage.of(template)
                : RecapMessage.of("result.veiled.chain.before_interaction", new RecapMessage.Sequence(prefix),
                    new RecapMessage.Nested(RecapMessage.of("result.veiled.interaction." + match.translationId() + ".clause")));
        }
        var plan = new VictoryTitlePlan(template, titleEvents.stream().map(ResultContribution::eventId).toList(),
            base.endingRuleIds(), contributions.stream().flatMap(event -> event.evidenceFactIds().stream()).distinct().toList());
        return new VictoryStory(title, subtitles, base.endingRuleIds(), contributions, edges, plan);
    }

    private List<ResultContribution> lineage(java.util.UUID player, int generation, String role, long through,
            List<ResultContribution> candidates, RecapFactIndex facts) {
        var result = new java.util.ArrayList<ResultContribution>();
        HistoricalIdentity current = null;
        for (int i = candidates.size() - 1; i >= 0; i--) {
            var prior = candidates.get(i);
            if (prior.eventId() > through) continue;
            var after = prior.subjects().get(1);
            boolean matches = current == null ? after.player().equals(player) && after.actualRoleId().equals(role)
                && (generation < 0 || after.roleGeneration() == generation)
                : after.player().equals(current.player()) && after.roleGeneration() == current.roleGeneration();
            if (matches && current == null && generation < 0) matches = facts.facts().stream().noneMatch(fact ->
                fact.id() > prior.eventId() && fact.id() <= through
                    && fact.value() instanceof net.methanium.veiled.game.history.role.RoleChangeRecord change && change.player().equals(player));
            if (matches) { result.add(prior); current = prior.actor(); }
        }
        java.util.Collections.reverse(result);
        return List.copyOf(result);
    }

    private record InteractionMatch(String translationId, Set<Long> consumedEventIds, List<Long> evidenceFactIds) {
        private InteractionMatch { consumedEventIds = Set.copyOf(consumedEventIds); evidenceFactIds = List.copyOf(evidenceFactIds); }
    }

    private InteractionMatch interactionMatch(WinDecision decision, List<ResultContribution> events, RecapFactIndex facts, long through) {
        String id = interaction(decision, events, facts, through);
        if (id == null) return null;
        int index = interactionContribution(id, events, decision);
        if (index < 0) return id.equals("heretic_saint") ? new InteractionMatch(id, Set.of(), List.of()) : null;
        var event = events.get(index);
        // These clauses claim an actual continuation, not merely temporal order.
        if (id.equals("scarlet_martyr") || id.equals("scarlet_general")) return null;
        return new InteractionMatch(id, Set.of(event.eventId()), event.evidenceFactIds());
    }

    private String interaction(WinDecision decision, List<ResultContribution> events, RecapFactIndex facts, long through) {
        var endings = decision.decisiveClaims().stream().map(WinClaim::ruleId).distinct().toList();
        var kinds = events.stream().map(ResultContribution::presentationId).collect(java.util.stream.Collectors.toSet());
        if (endings.size() == 2 && endings.contains("heretic_execution") && endings.contains("saint_executed")) {
            var evidence = decision.decisiveClaims().stream()
                .flatMap(claim -> facts.claimEvidence(claim, through).stream())
                .map(net.methanium.veiled.game.history.RecordedFact::value).toList();
            for (var heretic : evidence) if (heretic.ruleId().equals("heretic_execution"))
                for (var saint : evidence) if (saint.ruleId().equals("saint_executed") && heretic.target() != null
                        && heretic.target().equals(saint.target()) && heretic.supportingFactIds().stream().anyMatch(saint.supportingFactIds()::contains))
                    return "heretic_saint";
        }
        if (endings.size() == 2 && endings.contains("saint_executed") && endings.contains("mastermind_execution")
                && kinds.contains("mastermind_hold")) return "mastermind_saint";
        if (endings.size() != 1) return null;
        String ending = endings.getFirst();
        if (kinds.contains("decisive_registration")) {
            if (ending.equals("klutz_chose_evil")) return "registration_klutz";
            if (ending.equals("heretic_execution")) return "registration_heretic";
        }
        if (ending.equals("mayor_no_execution")) for (var fact : facts.facts()) {
            if (fact.id() <= through && fact.value() instanceof net.methanium.veiled.game.mechanics.win.model.WinTraceFact trace
                    && trace.kind() == net.methanium.veiled.game.mechanics.win.model.WinTraceFact.Kind.CLAIM_BLOCKED
                    && trace.blocker().functionalRoleId().equals("mayor") && trace.claim() != null
                    && trace.claim().ruleId().equals("general_deadline")) return "mayor_general";
        }
        if (ending.equals("mayor_no_execution")) {
            for (int i = events.size() - 1; i >= 0; i--) {
                var event = events.get(i);
                if (event.presentationId().equals("execution_pardon")) {
                    boolean saint = event.subjects().stream().anyMatch(subject -> subject.functionalRoleId().equals("saint"));
                    return saint ? "pardon_saint_mayor" : "pardon_mayor";
                }
                if (event.presentationId().equals("execution_veto")) return "veto_mayor";
            }
        }
        if (kinds.contains("mastermind_hold")) {
            if (ending.equals("mastermind_execution")) return "mastermind_execution";
            if (ending.equals("standard_good_no_instigator")) return "mastermind_no_execution";
        }
        if (kinds.contains("scarlet_succession")) {
            String matched = switch (ending) {
                case "martyr_executed" -> "scarlet_martyr";
                case "saint_executed" -> "scarlet_saint";
                case "heretic_execution" -> "scarlet_heretic";
                case "standard_good_no_instigator" -> "scarlet_good";
                default -> null;
            };
            if (matched != null) return matched;
            for (var event : events) if (event.presentationId().equals("scarlet_succession")
                    && event.subjects().get(1).actualRoleId().equals("hitman") && ending.equals("hitman_contract_complete")) return "scarlet_hitman";
            for (var event : events) if (event.presentationId().equals("scarlet_succession")
                    && event.subjects().get(1).actualRoleId().equals("general") && ending.equals("general_deadline")) return "scarlet_general";
        }
        if (kinds.contains("hydra_succession") && ending.equals("standard_good_no_instigator")) return "hydra_good";
        if (kinds.contains("imp_succession") && ending.equals("standard_bad_final_three")) return "imp_evil";
        return null;
    }

    private int interactionContribution(String interaction, List<ResultContribution> events, WinDecision decision) {
        String kind = interaction.startsWith("scarlet_") ? "scarlet_succession"
            : interaction.startsWith("mastermind_") ? "mastermind_hold"
            : interaction.startsWith("pardon_") ? "execution_pardon" : interaction.equals("veto_mayor") ? "execution_veto"
            : interaction.startsWith("registration_") ? "decisive_registration" : interaction.equals("mayor_general") ? "mayor_hold"
            : interaction.equals("hydra_good") ? "hydra_succession" : interaction.equals("imp_evil") ? "imp_succession" : "";
        for (int i = events.size() - 1; i >= 0; i--) {
            var event = events.get(i);
            if (!event.presentationId().equals(kind)) continue;
            if (interaction.equals("scarlet_hitman") || interaction.equals("scarlet_general")) {
                var after = event.subjects().get(1);
                boolean selectedHolder = decision.decisiveClaims().stream().anyMatch(claim -> claim.ownerIdentity() != null
                    && claim.ownerIdentity().player().equals(after.player()) && claim.ownerIdentity().roleGeneration() == after.roleGeneration()
                    && claim.ownerIdentity().actualRoleId().equals(after.actualRoleId()));
                if (!selectedHolder) continue;
            }
            return i;
        }
        return -1;
    }

    private RecapMessage detailedSubtitle(WinClaim claim, net.methanium.veiled.game.history.outcome.VictoryClaimEvidence evidence) {
        if (claim.owner() == null) return null;
        var owner = new RecapMessage.Player(claim.owner());
        String key = endingKey(claim.ruleId(), "subtitle");
        if (OWNER_SUBTITLES.contains(claim.ruleId())) return RecapMessage.of(key, owner);
        if (claim.ruleId().equals("standard_bad_final_three") && claim.ownerRoleId() != null)
            return RecapMessage.of(key, owner, new RecapMessage.Role(claim.ownerRoleId()));
        if (Set.of("hunter_trophies", "devourer_threshold", "martyr_executed").contains(claim.ruleId()) && evidence.quantity() != null)
            return RecapMessage.of(key, owner, new RecapMessage.Number(evidence.quantity()));
        if (evidence.target() == null) return null;
        var target = new RecapMessage.Player(evidence.target());
        if (claim.ruleId().equals("heretic_execution") && evidence.namedRoleId() != null)
            return RecapMessage.of(key, owner, new RecapMessage.Role(evidence.namedRoleId()), target);
        if (Set.of("fearmonger_execution", "prosecutor_execution", "demagogue_executions", "turncoat_execution",
                "klutz_chose_evil", "mastermind_execution").contains(claim.ruleId())) return RecapMessage.of(key, owner, target);
        return null;
    }

    private RecapSubtitle subtitle(WinClaim claim, long factId) {
        RecapMessage message;
        if (claim.ruleId().equals("standard_good_no_instigator")) {
            message = RecapMessage.of(endingKey(claim.ruleId(), "subtitle"));
        } else if (claim.owner() != null && claim.ownerRoleId() != null) {
            message = RecapMessage.of("result.veiled.ending.claim_owner.subtitle", new RecapMessage.Player(claim.owner()),
                new RecapMessage.Role(claim.ownerRoleId()));
        } else {
            message = RecapMessage.of("result.veiled.ending.claim.subtitle");
        }
        return new RecapSubtitle(message, factId > 0 ? List.of(factId) : List.of());
    }

    private String endingKey(String id, String part) {
        return "result.veiled.ending." + (ENDINGS.contains(id) ? id : "unknown") + "." + part;
    }
}
