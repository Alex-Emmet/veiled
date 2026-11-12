package net.methanium.veiled.game.action;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.UUID;
import java.util.stream.Collectors;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.history.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.NightProtectionRecord;
import net.methanium.veiled.game.history.NightStatusApplicationRecord;
import net.methanium.veiled.game.death.DeathRequest;
import net.methanium.veiled.game.death.DeathSource;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.death.LethalImmunityContext;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.role.RoleModifierBinding;
import net.methanium.veiled.game.status.StatusFlag;
import net.methanium.veiled.game.player.GamePlayer;

public final class EffectResolver {
    private final GameSession session;

    public EffectResolver(GameSession session) {
        this.session = session;
    }

    public EffectApplicationResult apply(List<AbilityResolution> results, DeathCause lethalCause) {
        for (AbilityResolution result : results) {
            if (result.successful()) continue;
            for (PlayerNoticeEffect notice : result.effects().notices()) {
                session.presentation().splash(notice.recipient(), "splash.veiled.ability_feedback.title", notice.translationKey());
                session.audit("private_ability_feedback", notice.toString());
            }
            session.views().publish(result.intent().actorId());
        }
        var applied = applySuccessful(results.stream().filter(AbilityResolution::successful).toList(), lethalCause);
        for (var result : results) {
            var status = result.effects().invalidated() ? net.methanium.veiled.game.history.ActionResolutionStatus.INVALIDATED
                : result.effects().wasApplied() ? net.methanium.veiled.game.history.ActionResolutionStatus.APPLIED
                : net.methanium.veiled.game.history.ActionResolutionStatus.NO_EFFECT;
            session.ledger().actionResolution(session.factContext(), new net.methanium.veiled.game.history.ActionResolutionRecord(
                result.executionId(), result.intent().actorId(), result.selectedAbilityInstanceId(), result.selectedAbilityId(),
                result.selectedRound() == null ? session.round() : result.selectedRound(),
                result.selectedPhase() == null ? session.phase() : result.selectedPhase(), status, result.effects().committedFactIds()));
        }
        return applied;
    }

    private void captureEach(List<AbilityResolution> results, java.util.function.Consumer<List<AbilityResolution>> commit) {
        for (var result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
                commit.accept(List.of(result));
            }
        }
    }

    private EffectApplicationResult applySuccessful(List<AbilityResolution> results, DeathCause lethalCause) {
        List<GameEvent> events = new ArrayList<>();
        Map<java.util.UUID, LethalAttempt.SourceRole> sourceRoles = results.stream()
            .flatMap(result -> result.effects().lethalAttempts().stream())
            .map(LethalAttempt::source).distinct()
            .collect(Collectors.toMap(source -> source, source -> {
                var role = session.player(source).role().definition();
                return new LethalAttempt.SourceRole(role.id(), session.player(source).effectiveTeam(), role.archetype());
            }));
        captureEach(results, this::removeStatuses);
        applyStatuses(results);
        for (AbilityResolution result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
            result.effects().causalFacts().forEach(fact -> {
                session.ledger().causalFact(session.factContext(), fact);
                session.selectedRoles().commit(fact);
                result.effects().applied();
            });
            if (result.effects().observations().isEmpty()) {
                for (var check : result.effects().registrationTrace()) {
                    session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.RegistrationCheckRecord(
                        result.intent().actorId(), result.ability().instanceId(), result.ability().definition().id(), check.subject(), check));
                }
            }
            for (var suppression : result.effects().suppressions()) {
                session.suppressions().apply(suppression);
                result.effects().applied();
                session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.AbilitySuppressionRecord(
                    session.round(), result.intent().actorId(), result.ability().definition().id(), suppression.target(),
                    suppression.abilityInstanceIds(), suppression.expiry()));
            }
            for (PlayerNoticeEffect notice : result.effects().notices()) {
                session.presentation().splash(notice.recipient(), "splash.veiled.ability_feedback.title", notice.translationKey());
                session.audit("private_ability_feedback", notice.toString());
            }
            for (PublicNoticeEffect notice : result.effects().publicNotices()) {
                result.effects().applied();
                session.recordPublicDeclaration(notice);
                session.presentation().splashAll(notice.titleTranslationKey(), notice.subtitleTranslationKey(),
                    notice.argument(), net.methanium.veiled.network.notice.UiNoticePriority.PUBLIC_DECLARATION, "declaration");
                session.audit("public_ability_feedback", result.ability().definition().id());
            }
            }
        }
        captureEach(results, this::applyNominationPlacementEffects);
        captureEach(results, this::applyCommittedEffects);
        captureEach(results, one -> applyTransforms(one, events));
        for (var result : results) {
            // Last committed change in stable resolution order wins.
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
                for (var change : result.effects().teamChanges()) {
                    var previous = session.player(change.target()).effectiveTeam();
                    session.selectedRoles().changeTeam(change);
                    if (previous != session.player(change.target()).effectiveTeam()) result.effects().applied();
                }
            }
        }
        captureEach(results, one -> applyRevivals(one, events));
        captureEach(results, this::applyRoleMemory);
        captureEach(results, this::applyMatchMemory);
        captureEach(results, this::applyKnowledge);
        captureEach(results, one -> applyExecutions(one, events));
        events.addAll(resolveLethalBatch(results, lethalCause, sourceRoles));
        captureEach(results, this::deliverObservations);
        addAbilityResolvedEvents(events, results);
        if (results.stream().anyMatch(result -> result.effects().hasSharedViewEffects())) {
            session.views().publishAll();
        } else {
            Set<UUID> recipients = new LinkedHashSet<>();
            for (var result : results) {
                recipients.add(result.intent().actorId());
                result.effects().knowledgeGrants().forEach(grant -> recipients.add(grant.recipient()));
                result.effects().observations().forEach(request -> recipients.add(request.observer()));
            }
            session.views().publishAffected(recipients);
        }
        return new EffectApplicationResult(events);
    }

    private void addAbilityResolvedEvents(List<GameEvent> events, List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            if (!result.successful()) continue;
            if (result.ability().nature() == net.methanium.veiled.game.ability.AbilityNature.APPARENT) continue;
            var targets = new LinkedHashSet<UUID>(result.intent().target().explicitPlayers());
            targets.addAll(result.effects().explicitTargets());
            events.add(new GameEvent.AbilityResolved(result.intent().actorId(),
                result.ability().instanceId(), result.ability().definition().id(), List.copyOf(targets)));
        }
    }

    private void applyMatchMemory(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            if (!result.successful()) continue;
            for (MatchMemoryEffect<?> effect : result.effects().matchMemoryEffects()) {
                effect.apply(session.memory());
                result.effects().applied();
            }
        }
    }

    private void applyCommittedEffects(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            if (!result.successful()) continue;
            var source = net.methanium.veiled.game.effect.CommittedEffectSource.from(session, result);
            if (!result.effects().executionWins().isEmpty()
                    || !result.effects().executionRegistrationWins().isEmpty() || !result.effects().executionPardons().isEmpty())
                result.effects().applied();
            for (var effect : result.effects().scheduledLethals()) {
                if (effect.prerequisite() != null && !result.effects().wasStatusApplied(effect.prerequisite())) continue;
                session.committedEffects().schedule(new net.methanium.veiled.game.effect.ScheduledLethalEffect(source, effect.target(),
                    effect.resolveRound(), effect.resolveStep(), effect.attackKind(), effect.policy()));
                result.effects().applied();
            }
            for (var effect : result.effects().executionWins()) session.committedEffects().addWinEffect(
                new net.methanium.veiled.game.effect.ExecutionWinEffect(source, effect.executionTarget(),
                    effect.nominationId(), effect.expiresAfterRound(), effect.winningTeam(), effect.priority(),
                    effect.ruleId(), effect.descriptionTranslationKey(), effect.ownerDeathExpiryAfterTick()));
            for (var effect : result.effects().executionRegistrationWins()) session.committedEffects().addExecutionRegistrationWin(
                new net.methanium.veiled.game.effect.ExecutionRegistrationWinEffect(source, effect.registeredRoleId(),
                    effect.winningTeam(), effect.priority(), effect.ruleId(), effect.descriptionTranslationKey(),
                    effect.expiry(), effect.expiry() == net.methanium.veiled.game.effect.CommittedEffectExpiry.END_OF_ROUND
                        ? session.round() : Integer.MAX_VALUE, session.currentTick()));
            for (var effect : result.effects().executionPardons()) session.committedEffects().addPardon(
                new net.methanium.veiled.game.effect.ExecutionPardonEffect(source, effect.target(), effect.expiresAfterRound()));
        }
    }

    private void removeStatuses(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (StatusRemoval removal : result.effects().statusRemovals()) {
                int before = session.player(removal.target()).statuses().size();
                if (removal.appliedRound() == null) {
                    session.statuses().remove(session.player(removal.target()), removal.status(), removal.source());
                } else {
                    session.statuses().remove(session.player(removal.target()), removal.status(), removal.source(), removal.appliedRound());
                }
                if (session.player(removal.target()).statuses().size() != before) result.effects().applied();
            }
        }
    }

    private void applyNominationPlacementEffects(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (NominationPlacementEffect effect : result.effects().nominationPlacementEffects()) {
                session.meeting().applyPlacementEffect(effect);
                result.effects().applied();
            }
        }
    }

    private void applyStatuses(List<AbilityResolution> results) {
        // Protection must apply before poison, including effects from the same night step.
        for (AbilityResolution result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
            var provenance = new EffectProvenance(result.intent().actorId(),
                result.ability().instanceId(), result.ability().definition().id());
            for (StatusApplication status : result.effects().statusApplications()) {
                if (status.status().flags().contains(StatusFlag.POISON_IMMUNE)) session.statuses().apply(status, provenance);
            }
            }
        }
        for (AbilityResolution result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
            EffectProvenance provenance = new EffectProvenance(result.intent().actorId(),
                result.ability().instanceId(), result.ability().definition().id());
            for (StatusApplication status : result.effects().statusApplications()) {
                if (!status.status().flags().contains(StatusFlag.POISON_IMMUNE)
                        && !session.statuses().apply(status, provenance)) continue;
                result.effects().statusApplied(status);
                if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                    session.ledger().statusApplication(session.factContext(), new NightStatusApplicationRecord(
                        session.round(), session.currentTick(), result.intent().actorId(),
                        result.ability().instanceId(), result.ability().definition().id(),
                        status.target(), status.status().id()));
                }
                result.effects().applied();
            }
            }
        }
    }

    private void applyKnowledge(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            for (KnowledgeGrant grant : result.effects().knowledgeGrants()) {
                result.effects().applied();
                session.player(grant.recipient()).knowledge().add(grant.entry());
                session.ledger().knowledgeGrant(session.factContext(), new net.methanium.veiled.game.history.KnowledgeGrantRecord(
                    grant.recipient(), result.ability().definition().id(), grant.entry()));
            }
        }
    }

    private void applyRoleMemory(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            boolean unreliableInformation = result.effects().unreliableInformationForced();
            for (RoleMemoryEffect effect : result.effects().roleMemoryEffects()) {
                result.effects().applied();
                switch (effect) {
                    case RoleMemoryEffect.Set<?> set -> applyRoleMemorySet(set);
                    case RoleMemoryEffect.Remove remove -> session.player(remove.target()).role().memory().remove(remove.key());
                }
            }
            for (RoleMemorySetEffect effect : result.effects().roleMemorySets()) {
                if (!unreliableInformation || effect.policy() == RoleMemoryEffectPolicy.ALWAYS) {
                    setMemory(session.player(effect.target()).role().memory(), effect);
                    result.effects().applied();
                }
            }
            for (RoleMemoryRemoveEffect effect : result.effects().roleMemoryRemovals()) {
                if (!unreliableInformation || effect.policy() == RoleMemoryEffectPolicy.ALWAYS) {
                    session.player(effect.target()).role().memory().remove(effect.key());
                    result.effects().applied();
                }
            }
            for (AbilityMemoryEffect effect : result.effects().abilityMemoryEffects()) {
                result.effects().applied();
                var ability = session.findAbility(session.player(effect.owner()), effect.abilityInstanceId());
                switch (effect) {
                    case AbilityMemoryEffect.Set<?> set -> setAbilityMemory(ability.memory(), set);
                    case AbilityMemoryEffect.Remove remove -> ability.memory().remove(remove.key());
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void setAbilityMemory(net.methanium.veiled.game.memory.RuntimeMemory memory,
            AbilityMemoryEffect.Set<?> effect) {
        var typed = (AbilityMemoryEffect.Set<T>) effect;
        memory.set(typed.key(), typed.value());
    }

    private <T> void applyRoleMemorySet(RoleMemoryEffect.Set<T> effect) {
        session.player(effect.target()).role().memory().set(effect.key(), effect.value());
    }

    @SuppressWarnings("unchecked")
    private static <T> void setMemory(net.methanium.veiled.game.memory.RuntimeMemory memory, RoleMemorySetEffect effect) {
        var key = (net.methanium.veiled.game.memory.MemoryKey<T>) effect.key();
        memory.set(key, key.type().cast(effect.value()));
    }

    private void applyTransforms(List<AbilityResolution> results, List<GameEvent> events) {
        for (AbilityResolution result : results) {
            for (RoleTransformEffect transform : result.effects().transformations()) {
                result.effects().applied();
                var before = net.methanium.veiled.game.history.HistoricalIdentity.from(session.player(transform.target()));
                String previous = session.player(transform.target()).role().definition().id();
                events.add(session.roles().transform(transform.target(), session.content().role(transform.newRoleId())));
                long changeId = session.ledger().recordFact(session.factContext(), new net.methanium.veiled.game.history.RoleChangeCauseRecord(
                    session.round(), session.currentTick(), transform.target(), transform.source(), result.ability().instanceId(),
                    result.ability().definition().id(), previous, transform.newRoleId())).id();
                if (transform.predecessor() != null) {
                    var evidence = new java.util.ArrayList<Long>();
                    for (var fact : session.ledger().timeline()) {
                        if ((transform.triggeringDeath() != null && transform.triggeringDeath().equals(fact.value()))
                                || (transform.triggeringExecution() != null && transform.triggeringExecution().equals(fact.value())))
                            evidence.add(fact.id());
                    }
                    evidence.add(changeId);
                    session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.SuccessionRecord(
                        result.ability().definition().id(), transform.predecessor(), before,
                        net.methanium.veiled.game.history.HistoricalIdentity.from(session.player(transform.target())),
                        transform.triggeringDeath(), transform.triggeringExecution(), evidence));
                }
            }
            for (var pair : result.effects().pairedTransforms()) {
                int firstGeneration = session.player(pair.first()).roleGeneration();
                int secondGeneration = session.player(pair.second()).roleGeneration();
                session.selectedRoles().transform(pair, events);
                if (firstGeneration != session.player(pair.first()).roleGeneration()
                        || secondGeneration != session.player(pair.second()).roleGeneration()) result.effects().applied();
            }
        }
    }

    private void applyRevivals(List<AbilityResolution> results, List<GameEvent> events) {
        for (AbilityResolution result : results) {
            for (ReviveEffect revive : result.effects().revivals()) {
                session.life().revive(revive.target()).ifPresent(event -> {
                    result.effects().applied();
                    events.add(event);
                    session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.RevivalRecord(
                        session.round(), session.currentTick(), revive.source(), result.ability().instanceId(),
                        result.ability().definition().id(), revive.target()));
                    session.presentation().splash(revive.target(), "splash.veiled.ability_feedback.title", "feedback.veiled.revived", "",
                        net.methanium.veiled.network.notice.UiNoticePriority.LIFE_EVENT, "life");
                });
            }
        }
    }

    private void applyExecutions(List<AbilityResolution> results, List<GameEvent> events) {
        for (AbilityResolution result : results) {
            for (ExecutionEffect execution : result.effects().executions()) {
                var resolved = session.execution().execute(execution);
                result.effects().applied();
                events.addAll(net.methanium.veiled.game.event.GameEvents.forDeaths(resolved.deaths()));
            }
        }
    }

    private List<GameEvent> resolveLethalBatch(List<AbilityResolution> results, DeathCause cause,
            Map<java.util.UUID, LethalAttempt.SourceRole> sourceRoles) {
        List<GameEvent> events = new ArrayList<>();
        List<ProtectionEffect> protections = new ArrayList<>();
        List<LethalRedirectEffect> redirects = new ArrayList<>();
        for (AbilityResolution result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
            for (ProtectionEffect protection : result.effects().protections()) {
                protections.add(protection);
                result.effects().applied();
                if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                    session.ledger().protection(session.factContext(), new NightProtectionRecord(session.round(),
                        session.currentTick(), result.intent().actorId(), result.ability().instanceId(),
                        result.ability().definition().id(), protection.target(), protection.scope()));
                }
            }
            redirects.addAll(result.effects().lethalRedirects());
            if (!result.effects().lethalRedirects().isEmpty()) result.effects().applied();
            }
        }
        Map<java.util.UUID, List<LethalAttempt>> grouped = new java.util.LinkedHashMap<>();
        if (session.phase() == MatchPhase.NIGHT_RESOLUTION && cause == DeathCause.NIGHT_KILL) {
            for (var attempt : session.selectedRoles().takeRetaliations()) {
                session.ledger().lethalAttempt(session.factContext(), new NightLethalAttemptRecord(session.round(),
                    session.currentTick(), attempt.source(), java.util.UUID.nameUUIDFromBytes(attempt.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    attempt.abilityId(), attempt.target(), attempt.attackKind(), attempt.sourceRole().team(), attempt.sourceRole().archetype()));
                var routed = routeAttempt(attempt, cause, protections, redirects);
                if (routed != null) grouped.computeIfAbsent(routed.victim(), victim -> new ArrayList<>()).add(routed.attempt());
            }
        }
        if (session.phase() == MatchPhase.NIGHT_RESOLUTION && cause == DeathCause.NIGHT_KILL) {
            for (var effect : session.committedEffects().takeDueLethals(session.round(),
                    net.methanium.veiled.game.ability.ResolutionStep.PROTECTION_AND_LETHAL)) {
                var source = effect.source();
                LethalAttempt attempt = new LethalAttempt(source.actor(), effect.target(), source.abilityId(),
                    effect.attackKind(), effect.policy(), new LethalAttempt.SourceRole(source.roleId(), source.team(), source.archetype()));
                RoutedAttempt routed = routeAttempt(attempt, cause, protections, redirects);
                if (routed != null) grouped.computeIfAbsent(routed.victim(), ignored -> new ArrayList<>()).add(routed.attempt());
                session.ledger().lethalAttempt(session.factContext(), new NightLethalAttemptRecord(session.round(),
                    session.currentTick(), source.actor(), source.abilityInstanceId(), source.abilityId(),
                    effect.target(), effect.attackKind(), source.team(), source.archetype()));
                session.audit("lethal_attempt", source.actor() + ":" + effect.target() + ":" + effect.attackKind());
            }
        }
        Map<net.methanium.veiled.game.history.ActionExecutionId, AbilityResolution> owners = new java.util.HashMap<>();
        for (AbilityResolution result : results) {
            try (var ignored = session.ledger().captureFacts(result.effects()::committedFact)) {
            for (LethalAttempt emitted : result.effects().lethalAttempts()) {
                LethalAttempt attempt = (emitted.sourceRole() == null
                    ? emitted.withSourceRole(sourceRoles.get(emitted.source())) : emitted).withExecutionId(result.executionId());
                owners.put(result.executionId(), result);
                if (session.phase() == MatchPhase.NIGHT_RESOLUTION) {
                    session.ledger().lethalAttempt(session.factContext(), new NightLethalAttemptRecord(session.round(),
                        session.currentTick(), attempt.source(), result.ability().instanceId(),
                        attempt.abilityId(), attempt.target(), attempt.attackKind(),
                        attempt.sourceRole().team(), attempt.sourceRole().archetype()));
                }
                session.audit("lethal_attempt", attempt.source() + ":" + attempt.target() + ":" + attempt.attackKind());
                if (attempt.attackKind() == net.methanium.veiled.game.death.AttackKind.DEMON_NIGHT_KILL
                        && attempt.sourceRole().team()
                            != net.methanium.veiled.game.role.Team.BAD) {
                    throw new IllegalStateException("Instigator night kill used by non-Bad role " + attempt.source());
                }
                RoutedAttempt routed = routeAttempt(attempt, cause, protections, redirects);
                if (routed != null) {
                    grouped.computeIfAbsent(routed.victim(), victim -> new ArrayList<>()).add(routed.attempt());
                }
            }
            }
        }
        List<DeathRequest> requests = new ArrayList<>();
        for (var entry : grouped.entrySet()) {
            DeathRequest resolved = resolveLethalChain(entry.getKey(), entry.getValue(), cause, protections, true);
            if (resolved != null) requests.add(resolved);
        }
        if (!requests.isEmpty()) {
            var finalRequests = session.deaths().replaceFinalLethal(requests, events);
            var records = session.deaths().finalizeResolved(finalRequests);
            for (var record : records) {
                var fact = session.ledger().timeline().stream().filter(entry -> entry.value() == record).findFirst().orElseThrow();
                for (var request : finalRequests) {
                    if (!request.victim().equals(record.victim())) continue;
                    for (var executionId : request.executionIds()) {
                        var owner = owners.get(executionId);
                        if (owner != null) {
                            owner.effects().committedFact(fact.id());
                            owner.effects().applied();
                        }
                    }
                }
            }
            events.addAll(net.methanium.veiled.game.event.GameEvents.forDeaths(records));
        }
        if (session.phase() == MatchPhase.NIGHT_RESOLUTION && cause == DeathCause.NIGHT_KILL) {
            session.statuses().expireAfterNightStep(session.round(),
                net.methanium.veiled.game.ability.ResolutionStep.PROTECTION_AND_LETHAL);
        }
        if (session.phase() == MatchPhase.NIGHT_RESOLUTION && cause == DeathCause.NIGHT_KILL)
            session.selectedRoles().reactToAttacks();
        return events;
    }

    private record RoutedAttempt(UUID victim, LethalAttempt attempt) {}

    private RoutedAttempt routeAttempt(LethalAttempt attempt, DeathCause cause,
            List<ProtectionEffect> protections, List<LethalRedirectEffect> redirects) {
        UUID victim = attempt.target();
        LethalAttempt routed = attempt;
        Set<UUID> visited = new LinkedHashSet<>();
        while (true) {
            if (!session.player(victim).alive()) return null;
            visited.add(victim);
            UUID currentVictim = victim;
            LethalAttempt currentAttempt = routed;
            LethalRedirectEffect redirect = redirects.stream()
                .filter(effect -> effect.matches(cause, currentAttempt, currentVictim))
                .sorted(java.util.Comparator.comparingInt((LethalRedirectEffect effect) -> session.player(effect.source()).seatIndex())
                    .thenComparing(effect -> effect.source().toString()).thenComparing(LethalRedirectEffect::abilityId))
                .findFirst().orElse(null);
            if (redirect == null) break;
            UUID next = redirect.redirectTarget();
            if (visited.contains(next)) {
                session.audit("death_redirect_cycle", visited + " -> " + next);
                break;
            }
            victim = next;
            routed = routed.targeting(victim);
        }
        session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.AttackReception(
            session.round(), routed.source(), victim, routed.abilityId(), routed.attackKind(), routed.executionId()));
        var surviving = survivingAgainstDefenses(victim, List.of(routed), cause, protections);
        return surviving.isEmpty() ? null : new RoutedAttempt(victim, surviving.getFirst());
    }

    private List<LethalAttempt> survivingAgainstDefenses(UUID victim, List<LethalAttempt> attempts,
            DeathCause batchCause, List<ProtectionEffect> protections) {
        GamePlayer target = session.player(victim);
        if (!target.alive()) return List.of();
        List<LethalAttempt> surviving = new ArrayList<>();
        for (LethalAttempt attempt : attempts) {
            boolean protectedTarget = !attempt.policy().ignoresProtection() && protections.stream()
                .anyMatch(protection -> protection.target().equals(victim)
                    && protection.blocks(batchCause, attempt));
            if (protectedTarget) continue;
            boolean roleImmune = target.role().functionalDefinition().lethalImmunities().stream()
                .filter(binding -> binding.active(session, target))
                .anyMatch(binding -> binding.modifier().blocks(new LethalImmunityContext(session, target), attempt));
            if (!attempt.policy().ignoresImmunity() && roleImmune) continue;
            boolean statusImmune = !attempt.policy().ignoresImmunity()
                && attempt.attackKind() == AttackKind.DEMON_NIGHT_KILL
                && session.statuses().hasFlag(target, StatusFlag.NIGHT_KILL_IMMUNE);
            if (statusImmune) continue;
            surviving.add(attempt);
        }
        return List.copyOf(surviving);
    }

    private DeathRequest deathRequest(UUID victim, List<LethalAttempt> attempts, DeathCause batchCause,
            boolean replaceable) {
        return new DeathRequest(victim, deathCause(attempts, batchCause), attempts.stream()
            .map(attempt -> new DeathSource(attempt.source(), attempt.abilityId(), attempt.attackKind(),
                attempt.sourceRole().team(), attempt.sourceRole().archetype())).toList(), replaceable, attempts);
    }

    private DeathRequest resolveLethalChain(UUID originalVictim, List<LethalAttempt> originalAttempts,
            DeathCause batchCause, List<ProtectionEffect> protections, boolean defensesAlreadyChecked) {
        /* Lethal precedence is protection, immunity, redirect, then repeat for each new victim. */
        UUID victim = originalVictim;
        List<LethalAttempt> attempts = List.copyOf(originalAttempts);
        Set<UUID> visited = new LinkedHashSet<>();
        boolean checkDefenses = !defensesAlreadyChecked;
        net.methanium.veiled.game.death.SuccessionCause succession = null;
        while (true) {
            if (!session.player(victim).alive()) return null;
            if (!visited.add(victim)) {
                session.audit("death_redirect_cycle", visited.toString());
                return null;
            }
            List<LethalAttempt> surviving = checkDefenses
                ? survivingAgainstDefenses(victim, attempts, batchCause, protections) : attempts;
            checkDefenses = true;
            if (surviving.isEmpty()) return null;
            boolean replaceable = surviving.stream().allMatch(attempt -> attempt.policy().replaceable());
            DeathRequest request = deathRequest(victim, surviving, batchCause, replaceable).withSuccessionCause(succession);
            if (!replaceable) return request;
            DeathRequest intercepted = session.deaths().interceptOnce(request);
            if (intercepted == null) return null;
            if (intercepted.victim().equals(victim)) {
                return intercepted;
            }
            UUID redirectedVictim = intercepted.victim();
            if (visited.contains(redirectedVictim)) {
                session.audit("death_redirect_cycle", victim + " -> " + redirectedVictim);
                return deathRequest(victim, surviving, request.cause(), true);
            }
            session.audit("death_redirect", victim + " -> " + redirectedVictim);
            victim = redirectedVictim;
            succession = intercepted.successionCause();
            attempts = intercepted.attempts().isEmpty() ? surviving : intercepted.attempts();
            batchCause = intercepted.cause();
        }
    }

    private DeathCause deathCause(List<LethalAttempt> attempts, DeathCause batchCause) {
        if (batchCause != DeathCause.NIGHT_KILL) return batchCause;
        return attempts.stream().allMatch(attempt -> attempt.attackKind()
                == net.methanium.veiled.game.death.AttackKind.DEMON_NIGHT_KILL)
            ? DeathCause.NIGHT_KILL : DeathCause.ABILITY;
    }

    private void deliverObservations(List<AbilityResolution> results) {
        for (AbilityResolution result : results) {
            var provenance = new net.methanium.veiled.game.information.InformationProvenance(
                result.effects().registrationTrace(), result.effects().unreliabilityCauses());
            for (ObservationRequest request : result.effects().observations()) {
                if (session.information().canReceive(session.player(request.observer()), request.recipientPolicy()))
                    result.effects().applied();
                ObservationRequest effective = result.effects().unreliableInformationForced()
                    ? request.forcedUnreliable() : request;
                session.information().resolve(effective, result.ability().definition().deliveryTiming(),
                    result.ability().definition().id(), provenance, result.selectedRound() == null ? session.round() : result.selectedRound(),
                    result.executionId());
            }
        }
    }
}
