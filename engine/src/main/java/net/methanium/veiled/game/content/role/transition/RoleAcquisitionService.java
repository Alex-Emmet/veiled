package net.methanium.veiled.game.content.role.transition;

import net.methanium.veiled.game.history.semantics.PassiveEvidenceFact;
import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.roles.policies.CoreAcquisitionPolicies;
import net.methanium.veiled.game.content.role.transition.policy.AcquisitionDescriptor.Identity;
import net.methanium.veiled.game.content.role.transition.policy.AcquisitionDescriptor.Kind;
import net.methanium.veiled.game.content.role.transition.policy.AcquisitionPolicy;
import net.methanium.veiled.game.knowledge.memory.MemoryKey;

import net.methanium.veiled.game.content.core.abilities.policy.HitmanEligibleRoles;
import net.methanium.veiled.game.content.core.abilities.policy.PlagueSchedule;

import net.methanium.veiled.game.content.core.roles.policies.TwinRules;


import net.methanium.veiled.game.content.core.roles.policies.HydraRules;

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
import net.methanium.veiled.game.mechanics.action.resolution.ProducedLethalValidator;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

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
        AcquisitionPolicy.Prepared acquisitionPolicy,
        UUID lunaticObserver, int observerGeneration, long observerLifeRevision,
        net.methanium.veiled.game.content.role.apparent.ApparentRoleState apparentState,
        PreparedReservations reservations, List<PrivateInformation> information,
        List<net.methanium.veiled.game.history.HistoryFact> facts, List<PendingAbilityPrompt> prompts, List<ParticipantState> participants) {
        public Plan {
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
        var descriptor = session.content().acquisitionPolicies().get(id);
        return descriptor != null && descriptor.kinds().contains(Kind.ADMINISTRATIVE);
    }

    public Plan prepare(UUID id, RoleDefinition destination, TeamPolicy policy) {
        return prepare(id, destination, new AcquisitionRequest(Kind.ADMINISTRATIVE, policy, null));
    }

    public record AcquisitionRequest(Kind kind, TeamPolicy teamPolicy, RoleDefinition selfAppearance) {
        public AcquisitionRequest {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(teamPolicy, "teamPolicy");
            if ((kind == Kind.APPARENT) != (selfAppearance != null)) {
                throw new IllegalArgumentException("An apparent acquisition requires an appearance");
            }
        }
    }

    public Plan prepare(UUID id, RoleDefinition destination, AcquisitionRequest request) {
        return beginPrepare(id, destination, request).finishBlocking();
    }

    // Detaches the identity, abilities and acquisition random now; start effects then evaluate under the caller's budget.
    public ExactWork<Plan> beginPrepare(UUID id, RoleDefinition destination, AcquisitionRequest request) {
        var player = session.requireParticipant(id);
        var ownerLife = net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(player);
        var descriptor = session.content().acquisitionPolicies().get(destination.id());
        if (descriptor == null || !descriptor.kinds().contains(request.kind()))
            throw new AcquisitionRejected("UNSUPPORTED_ACQUISITION");

        boolean administrative = request.kind() == Kind.ADMINISTRATIVE;
        TeamPolicy policy = request.teamPolicy();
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
        RoleDefinition functional = destination;
        net.methanium.veiled.game.participant.player.GamePlayer observer = null;
        net.methanium.veiled.game.content.role.apparent.ApparentRoleState apparentState = null;
        if (descriptor.identity() == Identity.LUNATIC) {
            RoleDefinition suppliedAppearance = request.selfAppearance();
            if (suppliedAppearance != null && (suppliedAppearance.archetype() != RoleArchetype.INSTIGATOR
                    || !net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.supports(suppliedAppearance.id()))) {
                throw new AcquisitionRejected("LUNATIC_APPEARANCE_UNAVAILABLE");
            }
            observer = session.playersBySeat().stream().filter(candidate -> !candidate.id().equals(id)
                && candidate.role() != null && candidate.role().definition().archetype() == RoleArchetype.INSTIGATOR
                && (suppliedAppearance != null || candidate.alive()
                    && net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.supports(candidate.role().definition().id())))
                .findFirst().orElseThrow(() -> new AcquisitionRejected("LUNATIC_OBSERVER_UNAVAILABLE"));
            identity.setApparentDefinition(suppliedAppearance == null ? observer.role().definition() : suppliedAppearance);
            apparentState = new net.methanium.veiled.game.content.role.apparent.ApparentRoleState();
            if (suppliedAppearance == null) apparentState.plagueStartRound = PlagueSchedule.firstAvailableNightRound(session);
        }
        boolean reserveAppearance = descriptor.identity() == Identity.DRUNK || descriptor.identity() == Identity.MUMMER;
        String issuance = "acquisition:" + id + ":" + player.roleGeneration() + ":" + destination.id();
        var reservations = session.absentGoodRoles().prepareAcquisition(id, issuance, destination, identity.apparentDefinition(),
            reserveAppearance, administrative && AbsentGoodRoleReservations.grantsPrimary(destination),
            destination.id().equals("snitch"), random);
        if (reserveAppearance) {
            functional = session.absentGoodRoles().appearance(id, issuance, reservations.assignments());
            if (!supports(functional.id()) || functional.id().equals(destination.id()))
                throw new AcquisitionRejected("UNSUPPORTED_FUNCTIONAL_ACQUISITION");
            identity.setApparentDefinition(functional);
            if (descriptor.identity() == Identity.MUMMER) {
                identity.setFunctionalDefinition(functional);
            }
        }
        var abilities = new ArrayList<AbilityInstance>();
        int generation = Math.incrementExact(player.roleGeneration());
        var definitions = observer == null ? functional.abilityIds().stream().map(session.content()::ability).toList()
            : net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.definitions(session, identity.apparentDefinition().id());
        for (var definition : definitions) {
            var ability = session.prepareAbilityInstance(id, generation, abilities.size(), definition);
            if (descriptor.identity() == Identity.DRUNK) ability.setExecutionMode(AbilityExecutionMode.DUD);
            if (observer != null) ability.setNature(AbilityNature.APPARENT);
            abilities.add(ability);
        }
        var preflight = new PolicyContext(id, administrative, random, identity);
        var preparedPolicy = session.content().acquisitionPolicies().get(functional.id()).policy().bind(preflight);
        var detached = new GamePlayer(id, 0, player.statuses());
        GamePlayer.RoleMutation.initialize(detached, identity,
            policy == TeamPolicy.KEEP_EFFECTIVE ? player.effectiveTeam() : null, List.of());
        detached.setSeatIndex(player.seatIndex());
        if (!player.alive()) detached.markDead();
        var starts = new ArrayList<AbilityInstance>();
        var facts = new ArrayList<net.methanium.veiled.game.history.HistoryFact>();
        var prompts = new ArrayList<PendingAbilityPrompt>();
        for (var ability : abilities) {
            if (ability.nature() == AbilityNature.APPARENT || ability.definition().trigger() != AbilityTrigger.START_OF_GAME) continue;
            String key = ability.definition().id();
            if (key.equals("instigator_safe_claims") || key.equals("prosecutor_target")) {
                ability.consume();
                continue;
            }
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
            if (!CoreAcquisitionPolicies.preparesStartEffect(key)) throw new AcquisitionRejected("UNSUPPORTED_START_EFFECT");
            starts.add(ability);
        }
        var replacement = new PreparedRoleChange(id, player.roleGeneration(), identity, abilities);
        long lifeRevision = player.lifeRevision();
        var oldTeam = player.effectiveTeam();
        var observerId = observer == null ? null : observer.id();
        int observerGeneration = observer == null ? 0 : observer.roleGeneration();
        long observerLifeRevision = observer == null ? 0 : observer.lifeRevision();
        var participants = participantStates();
        var apparent = apparentState;
        return ExactWork.sequence(starts, ability -> beginInformation(detached, ownerLife, ability, random, facts, reservations).map(info -> {
            ability.consume();
            return info;
        })).map(information -> new Plan(session.matchId().value(), replacement, lifeRevision, oldTeam, policy, preparedPolicy,
            observerId, observerGeneration, observerLifeRevision, apparent, reservations, information, facts, prompts,
            participants));
    }

    private List<ParticipantState> participantStates() {
        return session.playersBySeat().stream().map(player -> new ParticipantState(player.id(), player.roleGeneration(),
            player.lifeRevision(), player.effectiveTeam())).toList();
    }

    // Retains the detached identity, acquisition random and registration context across slices.
    private ExactWork<PrivateInformation> beginInformation(GamePlayer detached,
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary ownerLife, AbilityInstance ability, GameRandom random,
            List<net.methanium.veiled.game.history.HistoryFact> facts, PreparedReservations reservations) {
        boolean dud = ability.executionMode() == AbilityExecutionMode.DUD || session.statuses().hasFlag(detached, StatusFlag.DUD_ABILITIES);
        if (dud && ability.definition().dysfunctionPolicy() == DysfunctionPolicy.NO_EFFECT) return ExactWork.completed(null);
        if (ability.definition().id().equals("snitch_safe_claims")) {
            var bundles = reservations.bundles().values().stream().filter(bundle -> bundle.entitlement().purpose() == ClaimPurpose.SNITCH)
                .collect(java.util.stream.Collectors.toMap(bundle -> bundle.entitlement().recipient(), ClaimBundle::roleIds));
            var grants = net.methanium.veiled.game.content.core.abilities.information.SnitchInformation.grants(
                session, detached.id(), bundles::get, session.round(), session.phase());
            return ExactWork.completed(new PrivateInformation("snitch_safe_claims", List.of(), grants, InformationProvenance.empty()));
        }
        boolean unreliable = ability.definition().dysfunctionPolicy() == DysfunctionPolicy.UNRELIABLE_INFORMATION
            && (dud || session.statuses().hasFlag(detached, StatusFlag.POISONED));
        var context = new ResolutionContext(session, ability, detached, random, unreliable, ownerLife);
        var effects = new ResolutionAccumulator();
        return new ExactWork<>() {
            private ExactWork<Boolean> effect;
            private PrivateInformation result;

            @Override
            public boolean advance(net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget) {
                if (result != null) return true;
                try {
                    if (effect == null) effect = ability.definition().effect().begin(context,
                        new AbilityIntent(detached.id(), ability.instanceId(), new AbilityTarget.NoTarget()), effects);
                    if (!effect.advance(budget)) return false;
                    if (!effect.completedValue()) throw new AcquisitionRejected("ACQUISITION_INFORMATION_UNAVAILABLE");
                } catch (java.util.NoSuchElementException | IllegalStateException unavailable) {
                    throw new AcquisitionRejected("ACQUISITION_INFORMATION_UNAVAILABLE");
                }
                ProducedLethalValidator.validate(session.content(), ability.definition(), effects);
                result = information(detached, ability, dud, unreliable, context, effects, facts);
                return true;
            }

            @Override
            public PrivateInformation completedValue() {
                if (result == null) throw new IllegalStateException("Acquisition information is incomplete");
                return result;
            }

            @Override
            public void cancel() {
                if (effect != null) effect.cancel();
            }
        };
    }

    private PrivateInformation information(GamePlayer detached, AbilityInstance ability, boolean dud, boolean unreliable,
            ResolutionContext context, ResolutionAccumulator effects, List<net.methanium.veiled.game.history.HistoryFact> facts) {
        var emittedFacts = effects.causalFacts();
        if (ability.definition().dysfunctionPolicy() == DysfunctionPolicy.UNRELIABLE_INFORMATION
                && emittedFacts.stream().anyMatch(fact -> !(fact instanceof PassiveEvidenceFact))) {
            throw new AcquisitionRejected("ACQUISITION_INFORMATION_UNAVAILABLE");
        }
        for (var effect : effects.roleMemoryEffects()) {
            if (!effect.target().equals(detached.id())) throw new IllegalStateException("Acquisition changed another role's memory");
            switch (effect) {
                case RoleMemoryEffect.Set<?> set -> prepareMemory(detached.role(), set);
                case RoleMemoryEffect.Remove remove -> detached.role().memory().remove(remove.key());
            }
        }
        facts.addAll(emittedFacts);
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
        return new PrivateInformation(ability.definition().id(), effects.observations().stream()
            .map(request -> unreliable ? request.forcedUnreliable() : request).toList(), effects.knowledgeGrants(),
            new InformationProvenance(context.registration().trace(), causes));
    }

    private static <T> void prepareMemory(RoleInstance identity, RoleMemoryEffect.Set<T> effect) {
        identity.memory().set(effect.key(), effect.value());
    }

    public boolean current(Plan plan) {
        var player = session.findPlayer(plan.replacement().player());
        return session.matchId().value().equals(plan.matchId()) && player != null
            && player.roleGeneration() == plan.replacement().expectedGeneration() && player.lifeRevision() == plan.lifeRevision()
            && player.effectiveTeam() == plan.oldTeam()
            && plan.acquisitionPolicy().current(new PolicyReader())
            && session.absentGoodRoles().current(plan.reservations())
            && participantStates().equals(plan.participants())
            && (plan.lunaticObserver() == null || session.player(plan.lunaticObserver()).roleGeneration() == plan.observerGeneration()
                && session.player(plan.lunaticObserver()).lifeRevision() == plan.observerLifeRevision());
    }

    public Committed commit(Plan plan) {
        if (!current(plan)) throw new IllegalStateException("Role acquisition preconditions changed");
        var player = session.player(plan.replacement().player());
        String previous = player.role().definition().id();
        session.absentGoodRoles().commit(plan.reservations());
        session.roles().installPrepared(plan.replacement(), plan.policy() == TeamPolicy.KEEP_EFFECTIVE ? plan.oldTeam() : null);
        plan.acquisitionPolicy().install(session.memory()::set);
        for (var fact : plan.facts()) session.ledger().causalFact(session.factContext(), fact);
        if (plan.lunaticObserver() != null) {
            session.apparentRoles().install(player.id(), plan.apparentState());
            session.lunaticObservations().bindDirect(session.lunaticObservations().start(player), plan.lunaticObserver());
        }
        var fact = session.roles().finishPrepared(player.id(), previous);
        return new Committed(new GameEvent.RoleChanged(player.id(), previous, player.role().definition().id()), fact.id());
    }

    public void deliverInformation(Plan plan) {
        beginDeliverInformation(plan).finishBlocking();
    }

    // Prepares and delivers each committed observation in the original order under the caller's budget.
    public ExactWork<Void> beginDeliverInformation(Plan plan) {
        return ExactWork.sequence(plan.information(), info -> ExactWork.sequence(info.observations(), request ->
            session.information().beginResolve(request, DeliveryTiming.IMMEDIATE, info.ability(), info.provenance(), session.round(), null))
            .map(ignored -> {
                for (var grant : info.knowledge()) {
                    var knowledge = session.player(grant.recipient()).knowledge();
                    if (info.ability().equals("snitch_safe_claims") && knowledge.entries().stream().anyMatch(entry ->
                            entry.source().equals(grant.entry().source()) && entry.subject().equals(grant.entry().subject())
                            && entry.value().equals(grant.entry().value()))) continue;
                    knowledge.add(grant.entry());
                    session.ledger().knowledgeGrant(session.factContext(), new net.methanium.veiled.game.history.information.KnowledgeGrantRecord(
                        grant.recipient(), info.ability(), grant.entry()));
                }
                return true;
            })).then(ignored -> {
                if (!plan.prompts().isEmpty()) session.prompts().openBatch(plan.prompts());
                return ExactWork.sequence(plan.acquisitionPolicy().observations(), observation -> session.information().beginResolve(
                    observation, DeliveryTiming.IMMEDIATE, "prosecutor_target", InformationProvenance.empty(), session.round(), null));
            }).map(ignored -> {
                plan.reservations().bundles().values().stream()
                    .filter(bundle -> bundle.entitlement().purpose() == ClaimPurpose.PRIMARY)
                    .forEach(session.absentGoodRoles()::deliverPrimary);
                return null;
            });
    }

    private class PolicyReader implements AcquisitionPolicy.Read {
        @Override
        public <T> java.util.Optional<T> memory(MemoryKey<T> key) {
            return session.memory().get(key);
        }

        @Override
        public boolean eligibleProsecutorTarget(UUID owner, UUID target) {
            var player = session.findPlayer(target);
            return player != null && player.alive() && player.effectiveTeam() != Team.BAD && !target.equals(owner);
        }

        @Override
        public UUID livingHydraHolder() {
            return HydraRules.activeLivingHolder(session).map(GamePlayer::id).orElse(null);
        }
    }

    private final class PolicyContext extends PolicyReader implements AcquisitionPolicy.Prepare {
        private final UUID owner;
        private final boolean administrative;
        private final GameRandom random;
        private final RoleInstance identity;

        PolicyContext(UUID owner, boolean administrative, GameRandom random, RoleInstance identity) {
            this.owner = owner;
            this.administrative = administrative;
            this.random = random;
            this.identity = identity;
        }

        @Override public UUID owner() { return owner; }
        @Override public boolean administrative() { return administrative; }
        @Override public GameRandom random() { return random; }

        @Override
        public List<UUID> prosecutorTargets() {
            return session.players().stream().map(GamePlayer::id)
                .filter(target -> eligibleProsecutorTarget(owner, target)).sorted().toList();
        }

        @Override
        public List<String> hitmanTargetRoles() {
            return HitmanEligibleRoles.hitmanEligibleRoles(session.roster()).stream().map(RoleDefinition::id).toList();
        }

        @Override
        public boolean publicHitmanContract() {
            return session.matchParameters().roleRules().get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST);
        }

        @Override
        public int hitmanContractSize() {
            return session.matchParameters().roleRules().get(net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH);
        }

        @Override public int firstAvailableNight() { return PlagueSchedule.firstAvailableNightRound(session); }

        @Override
        public <T> void prepareIdentityMemory(MemoryKey<T> key, T value) {
            identity.memory().set(key, value);
        }
    }
}
