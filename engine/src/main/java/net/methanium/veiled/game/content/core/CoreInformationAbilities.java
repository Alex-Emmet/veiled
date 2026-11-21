package net.methanium.veiled.game.content.core;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.abilities.information.BellkeeperInformationDomains;
import net.methanium.veiled.game.content.core.abilities.information.CoreInformationDomains;
import net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters;
import net.methanium.veiled.game.content.core.roles.policies.InstigatorLeadership;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import net.methanium.veiled.game.content.core.abilities.information.JugglerInformation;

import net.methanium.veiled.game.knowledge.information.value.InformationSubject;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffectPolicy;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryRemoveEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemorySetEffect;
import net.methanium.veiled.game.knowledge.information.domain.InformationQueries;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomain;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomains;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.domain.GrimoireInformationDomains;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicRosterPossibilities;
import net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.history.query.MatchHistoryQueries;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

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
                net.methanium.veiled.game.session.state.MatchPhase.STARTING)));
            return true;
        });
        startingCandidateInformation("washerwoman_info", RoleArchetype.VILLAGER);
        startingCandidateInformation("librarian_info", RoleArchetype.BURDENER);
        startingCandidateInformation("investigator_info", RoleArchetype.ACCOMPLICE);
        AbilityBuilders.startInfo("chef_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            List<net.methanium.veiled.game.participant.player.GamePlayer> seats = context.session().seats().clockwise();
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
                CoreMemoryKeys.FORTUNE_RED_HERRING, context.random().choose(good).id()));
            return true;
        });
        AbilityBuilders.startInfo("grandmother_setup", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var good = context.session().players().stream()
                .filter(player -> !player.id().equals(intent.actorId()))
                .filter(player -> context.registration().resolve(player.id()).team() == Team.GOOD)
                .toList();
            if (!good.isEmpty()) {
                var linked = context.random().choose(good);
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.GRANDMOTHER_LINKED_PLAYER, linked.id()));
                observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                    InformationValue.playerRoles(List.of(new net.methanium.veiled.game.knowledge.information.value.PlayerRoleValue(
                        linked.id(), context.registration().resolve(linked.id()).roleId()))),
                    InformationRecipientPolicy.ALIVE_ONLY,
                    net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains.possibleGoodRegistrationClaim(intent.actorId()));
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

    private static void startingCandidateInformation(String id, RoleArchetype archetype) {
        AbilityBuilders.startInfo(id, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var reading = candidateTruth(context, intent.actorId(), archetype);
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM, reading.truth(), InformationRecipientPolicy.ALIVE_ONLY,
                net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains.candidateRole(intent.actorId(), archetype));
            return true;
        });
    }

    private static void observeHistoricalRegistration(net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator effects,
            UUID observer, boolean value, List<net.methanium.veiled.game.knowledge.information.domain.PublicBooleanDomains.HistoricalSubject> subjects,
            RoleArchetype archetype) {
        effects.observe(ObservationRequest.modifiable(observer, InformationSubject.none(), ObservationType.BOOLEAN_RESULT,
            InformationValue.yesNo(value), InformationRecipientPolicy.ALIVE_ONLY,
            net.methanium.veiled.game.knowledge.information.domain.PublicBooleanDomains.anyRegistration(observer, subjects, archetype)));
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
                    net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains.possibleRegisteredRole(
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
                    long eventId = net.methanium.veiled.game.knowledge.information.domain.PublicBooleanDomains.eventId(context.session(), record);
                    return new net.methanium.veiled.game.knowledge.information.domain.PublicBooleanDomains.HistoricalSubject(record.nominator(),
                        net.methanium.veiled.game.knowledge.information.domain.PublicBooleanDomains.aliveBeforeEvent(context.session(), record.nominator(), eventId), eventId);
                }).distinct().toList();
            observeHistoricalRegistration(effects, intent.actorId(), value, subjects, RoleArchetype.ACCOMPLICE);
            return true;
        });
        AbilityBuilders.nightlyInfo("flowergirl_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            boolean value = context.session().ledger().votesToday(context.selectedRound()).stream()
                .anyMatch(record -> record.lockedIntent() == VoteIntent.YES
                    && record.voterRegistration() != null
                    && record.voterRegistration().archetype() == RoleArchetype.INSTIGATOR);
            var subjects = context.session().ledger().votesToday(context.selectedRound()).stream()
                .filter(record -> record.lockedIntent() == VoteIntent.YES)
                .map(record -> new net.methanium.veiled.game.knowledge.information.domain.PublicBooleanDomains.HistoricalSubject(
                     record.voter(), record.aliveAtLock(),
                     net.methanium.veiled.game.knowledge.information.domain.PublicBooleanDomains.eventId(context.session(), record))).distinct().toList();
            observeHistoricalRegistration(effects, intent.actorId(), value, subjects, RoleArchetype.INSTIGATOR);
            return true;
        });
        AbilityBuilders.nightlyInfo("coroner_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            boolean value = context.session().ledger().deathsTonight(context.session().round()).stream()
                .anyMatch(record -> record.causedByGoodAbility());
            var request = ObservationRequest.modifiable(intent.actorId(), InformationSubject.none(), ObservationType.BOOLEAN_RESULT,
                InformationValue.yesNo(value), InformationRecipientPolicy.ALIVE_ONLY, CorePublicNightHistory.coroner(context.session(), intent.actorId()));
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
        JugglerInformation.registerResult();
    }

    static CandidateReading candidateTruth(net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext context,
            UUID observer, RoleArchetype archetype) {
        var holders = context.session().players().stream()
            .filter(player -> !player.id().equals(observer))
            .filter(player -> context.registration().resolve(player.id()).archetype() == archetype).toList();
        if (holders.isEmpty()) {
            return new CandidateReading(InformationValue.candidateNoMatch());
        }
        var holder = context.random().choose(holders);
        var decoys = context.session().players().stream()
            .filter(player -> !player.id().equals(observer) && !player.id().equals(holder.id())).toList();
        if (decoys.isEmpty()) throw new IllegalStateException("Candidate information needs a decoy");
        UUID decoy = context.random().choose(decoys).id();
        List<UUID> pair = java.util.stream.Stream.of(holder.id(), decoy)
            .sorted(java.util.Comparator.comparingInt(id -> context.session().player(id).seatIndex()))
            .toList();
        return new CandidateReading(InformationValue.candidateRole(pair,
            context.registration().resolve(holder.id()).roleId()));
    }

    static void observe(net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator effects, UUID observer, UUID subject,
            ObservationType type, InformationValue value, InformationRecipientPolicy recipient,
            InformationDomain domain) {
        effects.observe(ObservationRequest.modifiable(observer, InformationSubject.of(subject), type, value, recipient, domain));
    }

    static void observeFixed(net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator effects, UUID observer, UUID subject,
            ObservationType type, InformationValue value, InformationRecipientPolicy recipient) {
        effects.observe(ObservationRequest.fixed(observer, InformationSubject.of(subject), type, value, recipient));
    }

}
