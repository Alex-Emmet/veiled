package net.methanium.veiled.game.core;

import net.methanium.veiled.game.information.InformationSubject;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.DysfunctionPolicy;
import net.methanium.veiled.game.action.KnowledgeGrant;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.action.RoleMemoryEffect;
import net.methanium.veiled.game.action.RoleMemoryEffectPolicy;
import net.methanium.veiled.game.action.RoleMemoryRemoveEffect;
import net.methanium.veiled.game.action.RoleMemorySetEffect;
import net.methanium.veiled.game.information.InformationQueries;
import net.methanium.veiled.game.information.InformationDomain;
import net.methanium.veiled.game.information.InformationDomains;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.GrimoireInformationDomains;
import net.methanium.veiled.game.information.PublicRosterPossibilities;
import net.methanium.veiled.game.information.KnowledgeEntry;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.history.MatchHistoryQueries;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

final class CoreInformationAbilities {
    private CoreInformationAbilities() {}

    private record CandidateReading(InformationValue truth) {}

    static void startInformation() {
        AbilityBuilders.startInfo("instigator_safe_claims", (context, intent, effects) -> {
            if (!InstigatorLeadership.isStartingLeader(context.session(), intent.actorId())) return true;
            var claims = context.session().absentGoodRoles().reserveSafeClaims(
                CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT, context.player(intent.actorId()).role().definition());
            effects.knowledge(new KnowledgeGrant(intent.actorId(), new KnowledgeEntry(
                ObservationType.ROLE_ABSENT, InformationSubject.none(),
                InformationValue.roles(claims), "instigator_safe_claims", 0,
                net.methanium.veiled.game.MatchPhase.STARTING)));
            return true;
        });
        AbilityBuilders.startInfo("washerwoman_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var reading = candidateTruth(context, intent.actorId(), RoleArchetype.VILLAGER);
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                reading.truth(), InformationRecipientPolicy.ALIVE_ONLY,
                net.methanium.veiled.game.information.PublicInformationDomains.candidateRole(intent.actorId(), RoleArchetype.VILLAGER));
            return true;
        });
        AbilityBuilders.startInfo("librarian_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var reading = candidateTruth(context, intent.actorId(), RoleArchetype.BURDENER);
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                reading.truth(), InformationRecipientPolicy.ALIVE_ONLY,
                net.methanium.veiled.game.information.PublicInformationDomains.candidateRole(intent.actorId(), RoleArchetype.BURDENER));
            return true;
        });
        AbilityBuilders.startInfo("investigator_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var reading = candidateTruth(context, intent.actorId(), RoleArchetype.ACCOMPLICE);
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                reading.truth(), InformationRecipientPolicy.ALIVE_ONLY,
                net.methanium.veiled.game.information.PublicInformationDomains.candidateRole(intent.actorId(), RoleArchetype.ACCOMPLICE));
            return true;
        });
        AbilityBuilders.startInfo("chef_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            List<net.methanium.veiled.game.player.GamePlayer> seats = context.session().seats().clockwise();
            int count = 0;
            for (int i = 0; i < seats.size(); i++) {
                var first = seats.get(i);
                var second = seats.get((i + 1) % seats.size());
                if (context.registration().resolve(first.id()).team() == Team.BAD
                        && context.registration().resolve(second.id()).team() == Team.BAD) count++;
            }
            observe(effects, intent.actorId(), null, ObservationType.COUNT_RESULT, InformationValue.integer(count),
                InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.integers(
                    PublicRosterPossibilities.possibleChefCounts(context.session())));
            return true;
        });
        AbilityBuilders.startInfo("fortune_teller_setup", (context, intent, effects) -> {
            var good = context.session().players().stream()
                .filter(player -> !player.id().equals(intent.actorId()))
                .filter(player -> player.effectiveTeam() == Team.GOOD)
                .toList();
            if (!good.isEmpty()) effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                CoreMemoryKeys.FORTUNE_RED_HERRING, context.session().random().choose(good).id()));
            return true;
        });
        AbilityBuilders.startInfo("grandmother_setup", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var good = context.session().players().stream()
                .filter(player -> !player.id().equals(intent.actorId()))
                .filter(player -> context.registration().resolve(player.id()).team() == Team.GOOD)
                .toList();
            if (!good.isEmpty()) {
                var linked = context.session().random().choose(good);
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.GRANDMOTHER_LINKED_PLAYER, linked.id()));
                observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                    InformationValue.playerRoles(List.of(new net.methanium.veiled.game.information.PlayerRoleValue(
                        linked.id(), context.registration().resolve(linked.id()).roleId()))),
                    InformationRecipientPolicy.ALIVE_ONLY,
                    net.methanium.veiled.game.information.PublicInformationDomains.possibleGoodRegistrationClaim(intent.actorId()));
            }
            return true;
        });
        AbilityBuilders.startInfo("clockmaker_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var instigators = context.session().players().stream()
                .filter(player -> context.registration().resolve(player.id()).archetype() == RoleArchetype.INSTIGATOR).toList();
            var accomplices = context.session().players().stream()
                .filter(player -> context.registration().resolve(player.id()).archetype() == RoleArchetype.ACCOMPLICE).toList();
            int distance = Integer.MAX_VALUE;
            for (var instigator : instigators) for (var accomplice : accomplices) {
                distance = Math.min(distance, context.session().seats().circularDistance(instigator.id(), accomplice.id()));
            }
            observe(effects, intent.actorId(), null, ObservationType.COUNT_RESULT,
                InformationValue.integer(distance == Integer.MAX_VALUE ? 0 : distance),
                InformationRecipientPolicy.ALIVE_ONLY, CoreInformationDomains.clockmaker(context));
            return true;
        });
        AbilityBuilders.startInfo("godfather_info", (context, intent, effects) -> {
            List<String> roles = context.session().players().stream()
                .filter(player -> player.role().startingDefinition().archetype() == RoleArchetype.BURDENER)
                .map(player -> player.role().startingDefinition().id()).toList();
            observeFixed(effects, intent.actorId(), null, ObservationType.CUSTOM, InformationValue.roles(roles),
                InformationRecipientPolicy.ALIVE_ONLY);
            return true;
        });
    }

    static void nightlyInformation() {
        AbilityBuilders.nightlyInfo("empath_info", AbilityAvailability.ALWAYS, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var owner = context.player(intent.actorId());
            java.util.Set<UUID> neighbors = new java.util.LinkedHashSet<>();
            var previous = context.session().seats().previousAlive(owner);
            var next = context.session().seats().nextAlive(owner);
            if (previous != null) neighbors.add(previous.id());
            if (next != null) neighbors.add(next.id());
            int count = 0;
            for (UUID neighbor : neighbors) {
                if (context.registration().resolve(neighbor).team() == Team.BAD) count++;
            }
            var domain = CoreInformationDomains.empath(context, neighbors.size());
            var request = ObservationRequest.modifiable(owner.id(), new InformationSubject.None(),
                ObservationType.COUNT_RESULT, InformationValue.integer(count), InformationRecipientPolicy.ALIVE_ONLY, domain);
            effects.observe(request);
            return true;
        });
        AbilityBuilders.nightlyInfo("bellkeeper_info", AbilityAvailability.ALWAYS,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                var history = new MatchHistoryQueries(context.session().ledger());
                Set<UUID> neighbours = history.livingNeighboursAtNightStart(
                    context.selectedRound(), intent.actorId());
                boolean targeted = history.wasDirectlyTargetedByBadNightAbility(
                    context.selectedRound(), neighbours);
                var request = ObservationRequest.modifiable(intent.actorId(), InformationSubject.none(),
                    ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(targeted),
                    InformationRecipientPolicy.ALIVE_ONLY,
                    BellkeeperInformationDomains.forNight(context.selectedRound(), neighbours));
                effects.observe(request);
                return true;
            });
        AbilityBuilders.nightlyInfo("undertaker_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var execution = context.session().ledger().lastSuccessfulExecutionInRound(context.selectedRound());
            if (execution.isPresent()) {
                UUID target = execution.get().player();
                observe(effects, intent.actorId(), target, ObservationType.PLAYER_ROLE,
                    InformationQueries.registeredRole(context.registration(), target), InformationRecipientPolicy.ALIVE_ONLY,
                    net.methanium.veiled.game.information.PublicInformationDomains.possibleRegisteredRole(
                        intent.actorId(), target, context.player(target).alive()));
            }
            return true;
        });
        AbilityBuilders.nightlyInfo("oracle_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            int count = (int) context.session().players().stream().filter(player -> !player.alive())
                .filter(player -> context.registration().resolve(player.id()).team() == Team.BAD).count();
            var request = ObservationRequest.modifiable(intent.actorId(), new InformationSubject.None(),
                ObservationType.COUNT_RESULT, InformationValue.integer(count), InformationRecipientPolicy.ALIVE_ONLY,
                CoreInformationDomains.oracle(context));
            effects.observe(request);
            return true;
        });
        AbilityBuilders.nightlyInfo("town_crier_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            boolean value = context.session().ledger().nominationsToday(context.selectedRound()).stream()
                .anyMatch(record -> record.nominatorRegistration() != null
                    && record.nominatorRegistration().archetype() == RoleArchetype.ACCOMPLICE);
            var subjects = context.session().ledger().nominationsToday(context.selectedRound()).stream()
                .map(record -> {
                    long eventId = net.methanium.veiled.game.information.PublicBooleanDomains.eventId(context.session(), record);
                    return new net.methanium.veiled.game.information.PublicBooleanDomains.HistoricalSubject(record.nominator(),
                        net.methanium.veiled.game.information.PublicBooleanDomains.aliveBeforeEvent(context.session(), record.nominator(), eventId), eventId);
                }).distinct().toList();
            var request = ObservationRequest.modifiable(intent.actorId(), InformationSubject.none(), ObservationType.BOOLEAN_RESULT,
                InformationValue.yesNo(value), InformationRecipientPolicy.ALIVE_ONLY,
                net.methanium.veiled.game.information.PublicBooleanDomains.anyRegistration(intent.actorId(), subjects,
                    RoleArchetype.ACCOMPLICE));
            effects.observe(request);
            return true;
        });
        AbilityBuilders.nightlyInfo("flowergirl_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            boolean value = context.session().ledger().votesToday(context.selectedRound()).stream()
                .anyMatch(record -> record.lockedIntent() == VoteIntent.YES
                    && record.voterRegistration() != null
                    && record.voterRegistration().archetype() == RoleArchetype.INSTIGATOR);
            var subjects = context.session().ledger().votesToday(context.selectedRound()).stream()
                .filter(record -> record.lockedIntent() == VoteIntent.YES)
                .map(record -> new net.methanium.veiled.game.information.PublicBooleanDomains.HistoricalSubject(
                     record.voter(), record.aliveAtLock(),
                     net.methanium.veiled.game.information.PublicBooleanDomains.eventId(context.session(), record))).distinct().toList();
            var request = ObservationRequest.modifiable(intent.actorId(), InformationSubject.none(), ObservationType.BOOLEAN_RESULT,
                InformationValue.yesNo(value), InformationRecipientPolicy.ALIVE_ONLY,
                net.methanium.veiled.game.information.PublicBooleanDomains.anyRegistration(intent.actorId(), subjects,
                    RoleArchetype.INSTIGATOR));
            effects.observe(request);
            return true;
        });
        AbilityBuilders.nightlyInfo("coroner_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            boolean value = context.session().ledger().deathsTonight(context.session().round()).stream()
                .anyMatch(record -> record.causedByGoodAbility());
            var request = ObservationRequest.modifiable(intent.actorId(), InformationSubject.none(), ObservationType.BOOLEAN_RESULT,
                InformationValue.yesNo(value), InformationRecipientPolicy.ALIVE_ONLY, CorePublicNightHistory.coroner(intent.actorId()));
            effects.observe(request);
            return true;
        });
        AbilityBuilders.nightlyImmediateInfo("spy_grimoire", AbilityAvailability.ALWAYS,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                context.session().grimoire().snapshot(), InformationRecipientPolicy.ALIVE_ONLY,
                GrimoireInformationDomains.plausibleSnapshot());
            return true;
        });
        AbilityBuilders.nightlyInfo("juggler_result", context -> context.actor().role().memory()
                .get(CoreMemoryKeys.JUGGLER_GUESSES).isPresent()
                && !context.actor().role().memory().getOrDefault(CoreMemoryKeys.JUGGLER_RESULT_RESOLVED, false), DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            List<?> storedGuesses = context.player(intent.actorId()).role().memory().getOrDefault(
                CoreMemoryKeys.JUGGLER_GUESSES, List.of());
            var guesses = storedGuesses.stream().map(net.methanium.veiled.game.ability.PlayerRoleGuess.class::cast).toList();
            int correct = 0;
            for (var guess : guesses) {
                if (context.registration().resolve(guess.player()).roleId().equals(guess.roleId())) correct++;
            }
            ObservationRequest request = ObservationRequest.modifiable(intent.actorId(), new InformationSubject.None(),
                ObservationType.COUNT_RESULT, InformationValue.integer(correct), InformationRecipientPolicy.ALIVE_ONLY,
                net.methanium.veiled.game.information.PublicInformationDomains.jugglerCounts(intent.actorId(), guesses));
            if (context.player(intent.actorId()).role().memory()
                    .getOrDefault(CoreMemoryKeys.JUGGLER_RESULT_UNRELIABLE, false)) {
                request = request.forcedUnreliable();
            }
            effects.observe(request);
            effects.setRoleMemory(new RoleMemorySetEffect(intent.actorId(), CoreMemoryKeys.JUGGLER_RESULT_RESOLVED,
                true, RoleMemoryEffectPolicy.ALWAYS));
            effects.removeRoleMemory(new RoleMemoryRemoveEffect(intent.actorId(), CoreMemoryKeys.JUGGLER_GUESSES,
                RoleMemoryEffectPolicy.ALWAYS));
            effects.removeRoleMemory(new RoleMemoryRemoveEffect(intent.actorId(), CoreMemoryKeys.JUGGLER_RESULT_UNRELIABLE,
                RoleMemoryEffectPolicy.ALWAYS));
            return true;
        });
    }

    static CandidateReading candidateTruth(net.methanium.veiled.game.action.ResolutionContext context,
            UUID observer, RoleArchetype archetype) {
        var holders = context.session().players().stream()
            .filter(player -> !player.id().equals(observer))
            .filter(player -> context.registration().resolve(player.id()).archetype() == archetype).toList();
        if (holders.isEmpty()) {
            return new CandidateReading(InformationValue.candidateNoMatch());
        }
        var holder = context.session().random().choose(holders);
        var decoys = context.session().players().stream()
            .filter(player -> !player.id().equals(observer) && !player.id().equals(holder.id())).toList();
        if (decoys.isEmpty()) throw new IllegalStateException("Candidate information needs a decoy");
        UUID decoy = context.session().random().choose(decoys).id();
        List<UUID> pair = java.util.stream.Stream.of(holder.id(), decoy)
            .sorted(java.util.Comparator.comparingInt(id -> context.session().player(id).seatIndex()))
            .toList();
        return new CandidateReading(InformationValue.candidateRole(pair,
            context.registration().resolve(holder.id()).roleId()));
    }

    static void observe(net.methanium.veiled.game.action.ResolutionAccumulator effects, UUID observer, UUID subject,
            ObservationType type, InformationValue value, InformationRecipientPolicy recipient,
            InformationDomain domain) {
        effects.observe(ObservationRequest.modifiable(observer, InformationSubject.of(subject), type, value, recipient, domain));
    }

    static void observeFixed(net.methanium.veiled.game.action.ResolutionAccumulator effects, UUID observer, UUID subject,
            ObservationType type, InformationValue value, InformationRecipientPolicy recipient) {
        effects.observe(ObservationRequest.fixed(observer, InformationSubject.of(subject), type, value, recipient));
    }

}
