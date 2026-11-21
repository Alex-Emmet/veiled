package net.methanium.veiled.presentation.recap;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.ResultContextRecord;
import net.methanium.veiled.game.history.role.HistoricalIdentity;

import java.util.*;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.mechanics.win.model.WinDecision;
import net.methanium.veiled.presentation.recap.model.*;

// Selects recorded context only when it joins an actual result root or its lineage.
final class ResultContextProjector {
    record Selection(List<ResultContribution> contributions, List<RecapSubtitle> subtitles, List<ResultEdge> edges) {}
    Selection project(WinDecision decision, RecapFactIndex index, long through, List<ResultContribution> selected, List<RecapSubtitle> endings, Set<Long> decidingHistory) {
        var roots = new HashSet<Long>(decidingHistory);
        selected.forEach(event -> roots.addAll(event.evidenceFactIds())); endings.forEach(subtitle -> roots.addAll(subtitle.supportingFactIds()));
        var identities = new HashSet<HistoricalIdentity>();
        decision.decisiveClaims().forEach(claim -> { if (claim.ownerIdentity() != null) identities.add(claim.ownerIdentity()); });
        selected.forEach(event -> { if (event.actor() != null) identities.add(event.actor()); identities.addAll(event.subjects()); });
        var contributions = new ArrayList<ResultContribution>(); var subtitles = new ArrayList<RecapSubtitle>(); var edges = new ArrayList<ResultEdge>();
        for (var fact : index.facts()) {
            if (fact.id() > through) break;
            ResultContextRecord context = fact.value() instanceof ResultContextRecord record ? record : null;
            if (fact.value() instanceof net.methanium.veiled.game.mechanics.action.night.NightDeferralService.DeferredAction deferred) {
                var resolution = index.resolution(deferred.executionId()).orElse(null);
                if (resolution != null && resolution.id() <= through) {
                    var action = (ActionResolutionRecord) resolution.value();
                    var affected = new ArrayList<>(action.committedEffectFactIds()); affected.add(resolution.id()); affected.add(deferred.deferralFactId());
                    context = new ResultContextRecord(ResultContextRecord.Kind.NIGHT_DEFERRED, deferred.source(), List.of(), affected, "");
                }
            }
            if (fact.value() instanceof net.methanium.veiled.game.content.core.roles.policies.FoolInterception.FoolSaved saved && identities.contains(saved.identity()))
                context = new ResultContextRecord(ResultContextRecord.Kind.FOOL_SURVIVAL, saved.identity(), List.of(), List.of(fact.id()), "");
            if (context == null || context.actor() == null) continue;
            var captured = context;
            boolean linked = context.affectedFactIds().stream().anyMatch(roots::contains);
            boolean holder = identities.stream().anyMatch(identity -> identity.player().equals(captured.actor().player())
                && identity.roleGeneration() == captured.actor().roleGeneration());
            boolean relevant = switch (context.kind()) {
                case DEATH_DEFERRED, NIGHT_DEFERRED, REDIRECTED_SUCCESSION -> linked;
                case GENERAL_OBJECTIVE, HITMAN_UNFINISHED, FOOL_SURVIVAL -> holder;
                case VENDETTA_HOLD -> decision.decisiveClaims().stream().anyMatch(claim -> claim.ruleId().equals(captured.ruleId()))
                    || context.subjects().stream().anyMatch(identities::contains) || linked;
                case ABILITY_DEVOURED -> context.subjects().stream().anyMatch(identities::contains);
            };
            if (!relevant) continue;
            String id = switch (context.kind()) {
                case VENDETTA_HOLD -> "vendetta_aftermath"; case GENERAL_OBJECTIVE -> "general_objective";
                case HITMAN_UNFINISHED -> "hitman_unfinished"; case DEATH_DEFERRED -> "death_deferred";
                case NIGHT_DEFERRED -> "night_deferred"; case FOOL_SURVIVAL -> "fool_survival";
                case REDIRECTED_SUCCESSION -> "redirected_succession"; case ABILITY_DEVOURED -> "ability_devoured";
            };
            var evidence = new ArrayList<>(context.affectedFactIds()); evidence.add(fact.id());
            evidence.removeIf(value -> value <= 0 || value > through || index.fact(value).isEmpty());
            var kind = context.kind() == ResultContextRecord.Kind.DEATH_DEFERRED || context.kind() == ResultContextRecord.Kind.NIGHT_DEFERRED
                ? ResultContribution.Kind.ACTION_DEFERRED : ResultContribution.Kind.OBJECTIVE_CHANGED;
            var subjects = context.subjects();
            RecapMessage message;
            var actor = new RecapMessage.Player(context.actor().player());
            if (context.kind() == ResultContextRecord.Kind.REDIRECTED_SUCCESSION) {
                var succession = selected.stream().filter(event -> event.kind() == ResultContribution.Kind.SUCCESSION
                    && event.evidenceFactIds().stream().anyMatch(captured.affectedFactIds()::contains)).findFirst().orElse(null);
                if (succession == null || succession.subjects().size() < 2 || succession.presentationId().equals(id)) continue;
                message = RecapMessage.of("result.veiled.modifier." + id + ".subtitle", actor,
                    new RecapMessage.Player(succession.actor().player()), new RecapMessage.Player(succession.subjects().get(1).player()));
            } else if (context.kind() == ResultContextRecord.Kind.ABILITY_DEVOURED) {
                if (subjects.isEmpty()) continue;
                message = RecapMessage.of("result.veiled.modifier." + id + ".subtitle", actor,
                    new RecapMessage.Player(subjects.getFirst().player()), new RecapMessage.Nested(RecapPresentationRegistry.endingTitle(context.ruleId())));
            } else message = RecapMessage.of("result.veiled.modifier." + id + ".subtitle", actor);
            contributions.add(new ResultContribution(fact.id(), id, kind, context.actor(), subjects, evidence.stream().distinct().toList()));
            subtitles.add(new RecapSubtitle(message, evidence.stream().distinct().toList()));
            for (var event : selected) if (event.eventId() != fact.id() && event.evidenceFactIds().stream().anyMatch(context.affectedFactIds()::contains))
                edges.add(new ResultEdge(fact.id(), event.eventId(), ResultEdge.Relationship.PRESERVED_LINEAGE));
        }
        return new Selection(List.copyOf(contributions), List.copyOf(subtitles), List.copyOf(edges));
    }
}
