package net.methanium.veiled.game.content.role.transition;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.roles.definition.AcquisitionRoleCatalog;

import net.methanium.veiled.game.content.core.abilities.policy.HitmanEligibleRoles;
import net.methanium.veiled.game.content.core.abilities.policy.PlagueSchedule;

import net.methanium.veiled.game.content.core.roles.policies.TwinRules;
import net.methanium.veiled.game.content.core.abilities.event.NominationExecutionAbilities;


import net.methanium.veiled.game.content.core.roles.policies.HydraRules;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.roles.state.HitmanContract;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.participant.admin.TeamPolicy;
import net.methanium.veiled.game.content.core.*;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.mechanics.status.StatusFlag;

public final class RoleAcquisitionService {
    // Explicitly reviewed ordinary acquisitions. A missing hook alone is not proof of support.
    private static final Set<String> ORDINARY = Set.of("monk", "ravenkeeper", "virgin", "slayer", "soldier", "mayor",
        "gambler", "oracle", "empath", "undertaker", "town_crier", "flowergirl", "dreamer", "coroner", "seamstress",
        "chambermaid", "nightwatchman", "exorcist", "professor", "advocate", "farmer", "butler", "recluse", "saint",
        "moonchild", "tinkerer", "zealot", "klutz", "poisoner", "spy", "scarlet_woman", "baron", "assassin",
        "witch", "harridan", "agitator", "mastermind", "hostess", "taster", "innkeeper", "mourner", "beloved",
        "bodyguard", "pardoner", "fearmonger", "goblin", "martyr", "demagogue", "provocateur", "turncoat", "heretic");
    private static final Set<String> INSTIGATORS = Set.of("imp", "shabaloth", "po", "greater_imp", "fang_gu", "adder",
        "general", "devourer", "scythe", "plaguebearer", "hydra", "hitman", "hunter");
    private static final Set<String> ADDITIONAL = Set.of("washerwoman", "librarian", "investigator", "chef", "bellkeeper",
        "fortune_teller", "grandmother", "clockmaker", "juggler", "sage", "steward", "knight", "noble", "shugenja",
        "snitch", "godfather", "lookout", "healer", "suicide_bomber", "trap_maker", "floh");
    private static final Set<String> START_EFFECTS = Set.of("washerwoman_info", "librarian_info", "investigator_info",
        "chef_info", "fortune_teller_setup", "grandmother_setup", "clockmaker_info", "godfather_info", "steward_info",
        "knight_info", "noble_info", "shugenja_info", "snitch_safe_claims", "twin_pair", "goon_slot", "hostage_identity");

    public record PrivateInformation(String ability, List<ObservationRequest> observations, List<KnowledgeGrant> knowledge,
            InformationProvenance provenance) {
        public PrivateInformation { observations = List.copyOf(observations); knowledge = List.copyOf(knowledge); }
    }
    public record ParticipantState(UUID id, int generation, long lifeRevision, Team team) {}

    public static final class AcquisitionRejected extends RuntimeException {
        public AcquisitionRejected(String reason) { super(reason); }
        public String reason() { return getMessage(); }
    }
    public record Plan(UUID matchId, PreparedRoleChange replacement, long lifeRevision, Team oldTeam, TeamPolicy policy,
        AbsentGoodRoleReservations.ReservationPlan reservation, UUID observedProsecutor, UUID prosecutor,
        HitmanContract observedContract, HitmanContract contract, UUID observedHydra, List<String> claims,
        UUID lunaticObserver, int observerGeneration, long observerLifeRevision,
        net.methanium.veiled.game.content.role.apparent.ApparentRoleState apparentState,
        List<AbsentGoodRoleReservations.ReservationPlan> reservations, List<PrivateInformation> information,
        List<net.methanium.veiled.game.history.HistoryFact> facts, List<PendingAbilityPrompt> prompts, Integer observedTrophies, List<ParticipantState> participants) {
        public Plan {
            claims = List.copyOf(claims);
            reservations = List.copyOf(reservations);
            information = List.copyOf(information);
            facts = List.copyOf(facts);
            prompts = List.copyOf(prompts);
            participants = List.copyOf(participants);
        }
    }
    public record Committed(GameEvent.RoleChanged event, long roleChangeFactId) {}
    private final GameSession session;
    public RoleAcquisitionService(GameSession session) { this.session = session; }
    public boolean supports(String id) {
        return ORDINARY.contains(id) || INSTIGATORS.contains(id) || ADDITIONAL.contains(id)
            || CoreSelectedRoles.ROLE_IDS.contains(id) || AcquisitionRoleCatalog.IDS.contains(id)
            || Set.of("drunk", "prosecutor").contains(id);
    }
    public boolean supportsNaturalAcquisition(String id) {
        return supports(id);
    }

    public Plan prepare(UUID id, RoleDefinition destination, TeamPolicy policy) {
        return prepare(id, destination, policy, true);
    }

    public Plan prepare(UUID id, RoleDefinition destination, TeamPolicy policy, boolean administrative) {
        Objects.requireNonNull(policy, "policy");
        var player = session.requireParticipant(id);
        var ownerLife = net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(player);
        if (!supports(destination.id())) throw new AcquisitionRejected("UNSUPPORTED_ACQUISITION");
        final GameRandom random;
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            digest.update(java.nio.ByteBuffer.allocate(Long.BYTES).putLong(session.seed()).array());
            digest.update(("role_acquisition:" + id + ":" + player.roleGeneration() + ":" + destination.id())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            random = new GameRandom(java.nio.ByteBuffer.wrap(digest.digest()).getLong());
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
        var identity = new RoleInstance(player.role().startingDefinition(), destination, destination);
        AbsentGoodRoleReservations.ReservationPlan reservation = null;
        RoleDefinition functional = destination;
        net.methanium.veiled.game.participant.player.GamePlayer observer = null;
        net.methanium.veiled.game.content.role.apparent.ApparentRoleState apparentState = null;
        if (destination.id().equals("lunatic")) {
            observer = session.playersBySeat().stream().filter(candidate -> !candidate.id().equals(id)
                && candidate.alive() && candidate.role() != null
                && candidate.role().definition().archetype() == RoleArchetype.INSTIGATOR
                && net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.supports(candidate.role().definition().id()))
                .findFirst().orElseThrow(() -> new AcquisitionRejected("LUNATIC_OBSERVER_UNAVAILABLE"));
            identity.setApparentDefinition(observer.role().definition());
            apparentState = new net.methanium.veiled.game.content.role.apparent.ApparentRoleState();
            apparentState.plagueStartRound = PlagueSchedule.firstAvailableNightRound(session);
        }
        if (destination.id().equals("drunk") || destination.id().equals("mummer")) {
            reservation = session.absentGoodRoles().prepare(destination.id() + ":" + id, destination, random);
            functional = reservation.role();
            if (!supports(functional.id()) || functional.id().equals(destination.id()))
                throw new AcquisitionRejected("UNSUPPORTED_FUNCTIONAL_ACQUISITION");
            identity.setApparentDefinition(functional);
            if (destination.id().equals("mummer")) {
                identity.setFunctionalDefinition(functional);
            }
        }
        var abilities = new ArrayList<AbilityInstance>();
        int generation = Math.incrementExact(player.roleGeneration());
        var definitions = observer == null ? functional.abilityIds().stream().map(session.content()::ability).toList()
            : net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.definitions(session, identity.apparentDefinition().id());
        for (var definition : definitions) {
            var ability = session.prepareAbilityInstance(id, generation, abilities.size(), definition);
            if (destination.id().equals("drunk")) ability.setExecutionMode(AbilityExecutionMode.DUD);
            if (observer != null) ability.setNature(AbilityNature.APPARENT);
            abilities.add(ability);
        }
        if (functional.id().equals("plaguebearer")) identity.memory().set(CoreMemoryKeys.PLAGUE_START_ROUND,
            PlagueSchedule.firstAvailableNightRound(session));
        UUID observedProsecutor = session.memory().get(CoreMemoryKeys.PROSECUTOR_TARGET).orElse(null);
        UUID prosecutor = observedProsecutor;
        if (functional.id().equals("prosecutor") && prosecutor == null) {
            var eligible = session.players().stream().filter(candidate -> candidate.alive() && !candidate.id().equals(id)
                && candidate.effectiveTeam() != Team.BAD).map(candidate -> candidate.id()).sorted().toList();
            if (eligible.isEmpty()) throw new AcquisitionRejected("PROSECUTOR_TARGET_UNAVAILABLE");
            prosecutor = random.choose(eligible);
        }
        var observedContract = session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT).orElse(null);
        var contract = observedContract;
        if (functional.id().equals("hitman") && contract == null && administrative) {
            if (session.matchParameters().roleRules().get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST))
                throw new AcquisitionRejected("PUBLIC_CONTRACT_UNAVAILABLE");
            var eligible = HitmanEligibleRoles.hitmanEligibleRoles(session.roster());
            int count = session.matchParameters().roleRules().get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH);
            if (count < 1 || count > eligible.size()) throw new AcquisitionRejected("HITMAN_CONTRACT_UNAVAILABLE");
            contract = new HitmanContract(random.shuffled(eligible).stream().limit(count).map(RoleDefinition::id).toList(), Set.of());
        }
        UUID observedHydra = session.memory().get(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER).orElse(null);
        if (functional.id().equals("hydra") && observedHydra != null && !observedHydra.equals(id)
                && HydraRules.activeLivingHolder(session).map(holder -> holder.id().equals(observedHydra)).orElse(false)) throw new AcquisitionRejected("HYDRA_HOLDER_EXISTS");
        boolean needsClaims = administrative && (functional.archetype() == RoleArchetype.INSTIGATOR || observer != null);
        var reservations = new ArrayList<AbsentGoodRoleReservations.ReservationPlan>();
        if (reservation != null) reservations.add(reservation);
        var claimPlans = needsClaims ? session.absentGoodRoles().prepareSafeClaims(random, reservation)
            : List.<AbsentGoodRoleReservations.ReservationPlan>of();
        reservations.addAll(claimPlans);
        var claims = claimPlans.stream().map(claim -> claim.role().id()).toList();
        var detached = new GamePlayer(id, 0);
        detached.setRole(identity);
        detached.setTeamOverride(policy == TeamPolicy.KEEP_EFFECTIVE ? player.effectiveTeam() : null);
        detached.setSeatIndex(player.seatIndex());
        if (!player.alive()) detached.markDead();
        detached.statuses().addAll(player.statuses());
        var information = new ArrayList<PrivateInformation>();
        var facts = new ArrayList<net.methanium.veiled.game.history.HistoryFact>();
        var prompts = new ArrayList<PendingAbilityPrompt>();
        for (var ability : abilities) {
            if (ability.nature() == AbilityNature.APPARENT || ability.definition().trigger() != AbilityTrigger.START_OF_GAME) continue;
            String key = ability.definition().id();
            if (key.equals("instigator_safe_claims") || key.equals("prosecutor_target")) { ability.consume(); continue; }
            if (key.equals("heir_patron")) {
                if (session.players().stream().noneMatch(candidate -> candidate.alive() && !candidate.id().equals(id)))
                    throw new AcquisitionRejected("HEIR_PATRON_UNAVAILABLE");
                var spec = ability.definition().effectiveTargetSpec(new TargetSpecContext(session, detached, ability));
                prompts.add(new PendingAbilityPrompt(UUID.nameUUIDFromBytes((ability.instanceId() + ":acquisition")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8)), id, ability.instanceId(), new GameEvent.GameStarted(),
                    spec, ability.definition().promptVisibility(), net.methanium.veiled.game.session.random.TickMath.deadline(
                        session.currentTick(), session.config().triggeredPromptTimeoutTicks()), generation,
                    net.methanium.veiled.game.mechanics.prompt.PromptRoute.TRIGGER_NOW));
                continue;
            }
            if (!START_EFFECTS.contains(key)) throw new AcquisitionRejected("UNSUPPORTED_START_EFFECT");
            prepareInformation(detached, ownerLife, ability, random, information, facts);
            ability.consume();
        }
        Integer trophies = session.memory().get(CoreMemoryKeys.HUNTER_TROPHIES).orElse(null);
        return new Plan(session.matchId().value(), new PreparedRoleChange(id, player.roleGeneration(), identity, abilities),
            player.lifeRevision(), player.effectiveTeam(), policy, reservation, observedProsecutor, prosecutor,
            observedContract, contract, observedHydra, claims, observer == null ? null : observer.id(),
            observer == null ? 0 : observer.roleGeneration(), observer == null ? 0 : observer.lifeRevision(), apparentState,
            reservations, information, facts, prompts, trophies, participantStates());
    }

    private List<ParticipantState> participantStates() {
        return session.playersBySeat().stream().map(player -> new ParticipantState(player.id(), player.roleGeneration(),
            player.lifeRevision(), player.effectiveTeam())).toList();
    }

    private void prepareInformation(GamePlayer detached, net.methanium.veiled.game.mechanics.death.life.LifeBoundary ownerLife, AbilityInstance ability, GameRandom random,
            List<PrivateInformation> information, List<net.methanium.veiled.game.history.HistoryFact> facts) {
        boolean dud = ability.executionMode() == AbilityExecutionMode.DUD || session.statuses().hasFlag(detached, StatusFlag.DUD_ABILITIES);
        if (dud && ability.definition().dysfunctionPolicy() == DysfunctionPolicy.NO_EFFECT) return;
        boolean unreliable = ability.definition().dysfunctionPolicy() == DysfunctionPolicy.UNRELIABLE_INFORMATION
            && (dud || session.statuses().hasFlag(detached, StatusFlag.POISONED));
        var context = new ResolutionContext(session, ability, detached, random, unreliable, ownerLife);
        var effects = new ResolutionAccumulator();
        try {
            if (!ability.definition().effect().resolve(context,
                    new AbilityIntent(detached.id(), ability.instanceId(), new AbilityTarget.NoTarget()), effects))
                throw new AcquisitionRejected("ACQUISITION_INFORMATION_UNAVAILABLE");
        } catch (java.util.NoSuchElementException | IllegalStateException unavailable) {
            throw new AcquisitionRejected("ACQUISITION_INFORMATION_UNAVAILABLE");
        }
        for (var effect : effects.roleMemoryEffects()) {
            if (!effect.target().equals(detached.id())) throw new IllegalStateException("Acquisition changed another role's memory");
            switch (effect) {
                case RoleMemoryEffect.Set<?> set -> prepareMemory(detached.role(), set);
                case RoleMemoryEffect.Remove remove -> detached.role().memory().remove(remove.key());
            }
        }
        facts.addAll(effects.causalFacts());
        if (ability.definition().id().equals("twin_pair") && detached.role().definition().id().equals("evil_twin")) {
            var good = session.playersBySeat().stream().filter(player -> !player.id().equals(detached.id())
                && player.role().definition().id().equals("good_twin")).findFirst().orElseThrow();
            facts.add(new TwinRules.TwinPair(good.id(), detached.id()));
        }
        var causes = new java.util.HashSet<InformationUnreliabilityCause>();
        if (unreliable) {
            if (dud) causes.add(InformationUnreliabilityCause.DUD_ABILITY);
            if (session.statuses().hasFlag(detached, StatusFlag.POISONED)) causes.add(InformationUnreliabilityCause.POISONED);
        }
        information.add(new PrivateInformation(ability.definition().id(), effects.observations().stream()
            .map(request -> unreliable ? request.forcedUnreliable() : request).toList(), effects.knowledgeGrants(),
            new InformationProvenance(context.registration().trace(), causes)));
    }

    private static <T> void prepareMemory(RoleInstance identity, RoleMemoryEffect.Set<T> effect) {
        identity.memory().set(effect.key(), effect.value());
    }

    public boolean current(Plan plan) {
        var player = session.findPlayer(plan.replacement().player());
        String destination = plan.replacement().role().functionalDefinition().id();
        var prosecutorTarget = plan.prosecutor() == null ? null : session.findPlayer(plan.prosecutor());
        return session.matchId().value().equals(plan.matchId()) && player != null
            && player.roleGeneration() == plan.replacement().expectedGeneration() && player.lifeRevision() == plan.lifeRevision()
            && player.effectiveTeam() == plan.oldTeam() && (plan.reservation() == null || session.absentGoodRoles().current(plan.reservation()))
            && Objects.equals(session.memory().get(CoreMemoryKeys.PROSECUTOR_TARGET).orElse(null), plan.observedProsecutor())
            && (!destination.equals("prosecutor") || plan.observedProsecutor() != null
                || prosecutorTarget != null && prosecutorTarget.alive() && prosecutorTarget.effectiveTeam() != Team.BAD
                    && !prosecutorTarget.id().equals(player.id()))
            && session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT).orElse(null) == plan.observedContract()
            && Objects.equals(session.memory().get(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER).orElse(null), plan.observedHydra())
            && (!destination.equals("hydra") || plan.observedHydra() == null || plan.observedHydra().equals(player.id())
                || HydraRules.activeLivingHolder(session).isEmpty())
            && plan.reservations().stream().allMatch(session.absentGoodRoles()::current)
            && participantStates().equals(plan.participants())
            && Objects.equals(session.memory().get(CoreMemoryKeys.HUNTER_TROPHIES).orElse(null), plan.observedTrophies())
            && (plan.lunaticObserver() == null || session.player(plan.lunaticObserver()).roleGeneration() == plan.observerGeneration()
                && session.player(plan.lunaticObserver()).lifeRevision() == plan.observerLifeRevision());
    }

    public Committed commit(Plan plan) {
        if (!current(plan)) throw new IllegalStateException("Role acquisition preconditions changed");
        var player = session.player(plan.replacement().player());
        String previous = player.role().definition().id();
        session.absentGoodRoles().commitAll(plan.reservations());
        session.roles().installPrepared(plan.replacement(), plan.policy() == TeamPolicy.KEEP_EFFECTIVE ? plan.oldTeam() : null);
        String functional = player.role().functionalDefinition().id();
        if (functional.equals("prosecutor") && plan.observedProsecutor() == null)
            session.memory().set(CoreMemoryKeys.PROSECUTOR_TARGET, plan.prosecutor());
        if (functional.equals("hitman") && plan.observedContract() == null && plan.contract() != null)
            session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT, plan.contract());
        if (functional.equals("hydra")) session.memory().set(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER, player.id());
        if (functional.equals("hunter") && plan.observedTrophies() == null) session.memory().set(CoreMemoryKeys.HUNTER_TROPHIES, 0);
        for (var fact : plan.facts()) session.ledger().causalFact(session.factContext(), fact);
        if (plan.lunaticObserver() != null) {
            session.apparentRoles().install(player.id(), plan.apparentState());
            session.lunaticObservations().bindDirect(session.lunaticObservations().start(player), plan.lunaticObserver());
        }
        var fact = session.roles().finishPrepared(player.id(), previous);
        return new Committed(new GameEvent.RoleChanged(player.id(), previous, player.role().definition().id()), fact.id());
    }

    public void deliverInformation(Plan plan) {
        var player = session.player(plan.replacement().player());
        for (var info : plan.information()) {
            for (var request : info.observations()) session.information().resolve(request, DeliveryTiming.IMMEDIATE,
                info.ability(), info.provenance());
            for (var grant : info.knowledge()) {
                session.player(grant.recipient()).knowledge().add(grant.entry());
                session.ledger().knowledgeGrant(session.factContext(), new net.methanium.veiled.game.history.information.KnowledgeGrantRecord(
                    grant.recipient(), info.ability(), grant.entry()));
            }
        }
        if (!plan.prompts().isEmpty()) session.prompts().openBatch(plan.prompts());
        if (player.role().functionalDefinition().id().equals("prosecutor")) session.information().resolve(NominationExecutionAbilities.prosecutorObservation(player.id(), plan.prosecutor()),
            DeliveryTiming.IMMEDIATE, "prosecutor_target");
        if (!plan.claims().isEmpty()) {
            var entry = new net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry(
                net.methanium.veiled.game.knowledge.information.delivery.ObservationType.ROLE_ABSENT,
                net.methanium.veiled.game.knowledge.information.value.InformationSubject.none(),
                net.methanium.veiled.game.knowledge.information.value.InformationValue.roles(plan.claims()), "instigator_safe_claims", session.round(), session.phase());
            player.knowledge().add(entry);
            session.ledger().knowledgeGrant(session.factContext(), new net.methanium.veiled.game.history.information.KnowledgeGrantRecord(player.id(), "instigator_safe_claims", entry));
        }
    }
}
