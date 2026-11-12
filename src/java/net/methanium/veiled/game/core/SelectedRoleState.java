package net.methanium.veiled.game.core;

import java.util.*;
import net.methanium.veiled.game.*;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.*;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.information.*;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.*;
import net.methanium.veiled.game.status.StatusLifetime;

/** Commitments belong to the match, not to replaceable role or ability instances. */
public final class SelectedRoleState {
    public record Redirect(UUID source, UUID from, UUID to, int dueRound) {}
    public record Redirected(UUID decisionId, UUID source, UUID from, UUID to, int round) {}
    public record LockedDecision(UUID decisionId, long lockedOrder, UUID actor, UUID ability, AbilityTarget originalTarget, int round) {}
    public record Suppression(UUID source, UUID target, int round) {}
    public record Collection(UUID source, UUID target, int selectedRound, int resolveRound, ActionExecutionId executionId) {}
    public record Guard(UUID source, UUID target, int round, int selectedRound, ActionExecutionId executionId) {}
    public record Patron(UUID heir, UUID patron) {}
    public record Retaliation(UUID source, String executionId, List<UUID> voters, int round, LethalAttempt.SourceRole role) {
        public Retaliation { voters = List.copyOf(voters); }
    }
    public record Borrow(UUID owner, String role, String ability, int round) {}
    public record AllegianceChanged(int round, UUID player, Team former, Team next, UUID source, String reason) {}
    public record PairedTransformation(PairedRoleTransformEffect effect) {}
    public record ObservationCopied(long deliveryId, UUID collector, UUID recipient) {}
    public record BoardVeto(UUID councillor, UUID target, long nominationId, HistoricalIdentity sourceIdentity,
            HistoricalIdentity targetIdentity) {
        public BoardVeto(UUID councillor, UUID target, long nominationId) { this(councillor, target, nominationId, null, null); }
    }
    public record OncePerMatchUse(UUID owner, String abilityId, UUID instance) {}
    public record RetaliationResolved(Retaliation commitment, UUID target) {}
    public record VigilantTriggered(Guard choice, UUID poisonedPlayer) {}
    private final GameSession session;
    private final Set<Object> consumed = new HashSet<>();
    private final Map<UUID, Borrow> grants = new LinkedHashMap<>();
    private final Set<UUID> expiredGrants = new HashSet<>();
    private final Map<UUID, Map.Entry<Redirect, Redirected>> pendingRewrites = new HashMap<>();

    public SelectedRoleState(GameSession session) { this.session = session; }

    public <T> List<T> facts(Class<T> type) {
        return session.ledger().timeline().stream().map(RecordedFact::value)
            .filter(type::isInstance).map(type::cast).toList();
    }

    public boolean actual(UUID player, String role) {
        return session.player(player).role().definition().id().equals(role);
    }

    public void commit(Object fact) {
        if (fact instanceof Borrow grant && consumed.add(grant)) {
            if (!CoreSelectedRoleAbilities.BORROWABLE.contains(grant.ability())) throw new IllegalArgumentException("Unsupported borrowed ability " + grant.ability());
            var owner = session.player(grant.owner());
            if (!owner.alive() || !actual(owner.id(), "grave_robber")) return;
            var ability = session.newAbilityInstance(owner, session.content().ability(grant.ability()));
            owner.abilities().add(ability);
            grants.put(ability.instanceId(), grant);
        }
        if (fact instanceof BoardVeto veto && consumed.add(veto)) session.meeting().veto(veto.target(), veto.nominationId());
    }

    public void expireGrants() {
        for (var entry : List.copyOf(grants.entrySet())) {
            var grant = entry.getValue();
            if (grant.round() < session.round() || !session.player(grant.owner()).alive() || !actual(grant.owner(), "grave_robber")) {
                session.actions().invalidateAbility(entry.getKey());
                session.player(grant.owner()).abilities().removeIf(ability -> ability.instanceId().equals(entry.getKey()));
                grants.remove(entry.getKey());
                expiredGrants.add(entry.getKey());
            }
        }
    }

    public boolean grantAvailable(AbilityInstance ability) {
        var grant = grants.get(ability.instanceId());
        return !expiredGrants.contains(ability.instanceId()) && (grant == null || grant.round() == session.round());
    }
    public boolean grantAvailable(AbilityInstance ability, int selectedRound) {
        if (grantAvailable(ability)) return true;
        return facts(Borrow.class).stream().anyMatch(grant -> grant.round() == selectedRound
            && grant.ability().equals(ability.definition().id())
            && session.ledger().abilityDecisionsInRound(selectedRound).stream().anyMatch(decision ->
                decision.abilityInstanceId().equals(ability.instanceId()) && decision.actor().equals(grant.owner())
                    && decision.kind() == AbilityDecisionRecord.DecisionKind.SELECTED));
    }
    public boolean borrowed(AbilityInstance ability) { return grants.containsKey(ability.instanceId()); }

    public void changeTeam(TeamChangeEffect effect) {
        var player = session.player(effect.target());
        Team previous = player.effectiveTeam();
        player.setTeamOverride(effect.team());
        if (previous == effect.team()) return;
        session.ledger().causalFact(session.factContext(), new AllegianceChanged(session.round(), player.id(), previous,
            effect.team(), effect.source(), effect.reason()));
        refreshIdentityKnowledge();
        session.views().publishAll();
    }

    public void transform(PairedRoleTransformEffect effect, List<GameEvent> events) {
        if (effect.cause().equals("snake_charmer")) {
            session.roleTransitions().snakeCharm(effect, events);
            return;
        }
        var first = session.player(effect.first());
        var second = session.player(effect.second());
        var firstRole = session.content().role(effect.firstRoleId());
        var secondRole = session.content().role(effect.secondRoleId());
        var appearance = session.content().role(effect.expectedSecondRole());
        java.util.stream.Stream.concat(firstRole.abilityIds().stream(), secondRole.abilityIds().stream()).forEach(session.content()::ability);
        if (first.id().equals(second.id()) || !first.alive() || !second.alive()
                || first.roleGeneration() != effect.firstGeneration() || second.roleGeneration() != effect.secondGeneration()
                || secondRole.id().equals("lunatic") && appearance.archetype() != RoleArchetype.INSTIGATOR
                || !actual(first.id(), effect.expectedFirstRole()) || !actual(second.id(), effect.expectedSecondRole())) {
            session.audit("stale_paired_transformation", effect.toString());
            return;
        }
        session.views().mutate(() -> {
            events.add(session.roles().transform(first.id(), firstRole));
            events.add(session.roles().transform(second.id(), secondRole, appearance));
        });
        session.ledger().causalFact(session.factContext(), new PairedTransformation(effect));
    }

    public void presentLunatic(GamePlayer player, String roleId) {
        var apparent = session.content().role(roleId);
        if (apparent.archetype() != RoleArchetype.INSTIGATOR) throw new IllegalArgumentException("Lunatic requires Instigator identity");
        player.role().setApparentDefinition(apparent);
        session.apparentRoles().install(player.id(), new net.methanium.veiled.game.role.apparent.ApparentRoleState());
        net.methanium.veiled.game.role.apparent.ApparentRoleProfiles.install(session, player, roleId);
        session.lunaticObservations().start(player);
    }

    public void refreshIdentityKnowledge() {
        session.lunaticObservations().refreshIdentities();
    }

    public void locked(GamePlayer actor, AbilityInstance ability, AbilityTarget target) {
        if (ability.definition().id().equals("registrar_info")) session.ledger().causalFact(session.factContext(),
            new OncePerMatchUse(actor.id(), ability.definition().id(), ability.instanceId()));
        if (ability.definition().trigger() == AbilityTrigger.ACTIVE_NIGHT) {
            UUID decisionId = UUID.nameUUIDFromBytes((session.matchId().value() + ":decision:" + session.round() + ":" + ability.instanceId())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            session.ledger().causalFact(session.factContext(), new LockedDecision(decisionId, session.ledger().latestFactId() + 1,
                actor.id(), ability.instanceId(), target, session.round()));
        }
    }

    public boolean suppress(GamePlayer actor, AbilityInstance ability) {
        if (ability.definition().trigger() != AbilityTrigger.ACTIVE_NIGHT) return false;
        for (var token : facts(Suppression.class)) {
            if (token.target().equals(actor.id()) && token.round() == session.round() && consumed.add(token)) return true;
        }
        return false;
    }

    /** Actions use resolution step, seat and ability order; competing redirects use committed ledger order. No chaining. */
    public AbilityIntent rewrite(AbilityIntent intent, AbilityInstance ability, int selectedRound) {
        if (ability.definition().trigger() != AbilityTrigger.ACTIVE_NIGHT
                || ability.nature() == AbilityNature.APPARENT
                || intent.target().explicitPlayers().size() != 1) return intent;
        UUID original = intent.target().explicitPlayers().getFirst();
        for (var redirect : facts(Redirect.class)) {
            if (redirect.dueRound() != selectedRound || consumed.contains(redirect) || !redirect.from().equals(original)) continue;
            var target = intent.target().replaceSinglePlayer(redirect.to());
            var actor = session.player(intent.actorId());
            var spec = ability.definition().effectiveTargetSpec(new TargetSpecContext(session, actor, ability));
            if (!AbilityTargetValidator.valid(session, actor, ability, spec, intent.target())
                    || !AbilityTargetValidator.valid(session, actor, ability, spec, target)) continue;
            consumed.add(redirect);
            UUID decision = facts(LockedDecision.class).stream().filter(locked -> locked.round() == selectedRound
                && locked.ability().equals(intent.abilityInstanceId())).map(LockedDecision::decisionId).findFirst().orElse(intent.abilityInstanceId());
            pendingRewrites.put(intent.abilityInstanceId(), Map.entry(redirect, new Redirected(decision, redirect.source(),
                 original, redirect.to(), selectedRound)));
            return new AbilityIntent(intent.actorId(), intent.abilityInstanceId(), target);
        }
        return intent;
    }

    public void finishRewrite(UUID ability, boolean successful, ResolutionAccumulator output) {
        var pending = pendingRewrites.remove(ability);
        if (pending == null) return;
        if (successful) output.causalFact(pending.getValue());
        else consumed.remove(pending.getKey());
    }

    public void copyObservation(Observation observation) {
        long delivery = session.ledger().latestFactId();
        if (observation.sourceAbilityId().startsWith("collector_copy/") || observation.deliveredValue().type() == InformationValueType.GRIMOIRE) return;
        for (var collection : facts(Collection.class)) {
            if (collection.selectedRound() != observation.sourceRound()
                    || !collection.target().equals(observation.observer())
                    || consumed.contains(collection) || !session.player(collection.source()).alive()) continue;
            consumed.add(collection);
            session.information().deliverCopy(new Observation(observation.type(), collection.source(), observation.subject(),
                observation.deliveredValue(), observation.deliveredValue(), InformationRecipientPolicy.ALIVE_ONLY,
                observation.sourceRound(), observation.sourcePhase(), "collector_copy/" + observation.sourceAbilityId(), false,
                InformationProvenance.empty(), observation.plausibleValues(), observation.executionId(), observation.generationFactId()));
            session.ledger().causalFact(session.factContext(), new ObservationCopied(delivery, collection.source(), observation.observer()));
            session.views().publish(collection.source());
        }
    }

    public void reactToAttacks() {
        var attempts = facts(AttackReception.class).stream().filter(attempt -> attempt.round() == session.round()).toList();
        for (var guard : facts(Guard.class)) {
            if (guard.round() != session.round() || consumed.contains(guard)
                    || attempts.stream().noneMatch(attempt -> attempt.recipient().equals(guard.target())
                        && attempt.kind() == net.methanium.veiled.game.death.AttackKind.DEMON_NIGHT_KILL)) continue;
            consumed.add(guard);
            var evil = session.playersBySeat().stream().filter(GamePlayer::alive).filter(player -> player.effectiveTeam() == Team.BAD).toList();
            if (evil.isEmpty()) continue;
            var target = session.random().choose(evil);
            session.ledger().causalFact(session.factContext(), new VigilantTriggered(guard, target.id()));
            session.statuses().apply(new StatusApplication(guard.source(), target.id(), CoreStatuses.POISONED, 1,
                new StatusLifetime.EndOfDay(session.round() + 1)), new EffectProvenance(guard.source(),
                    UUID.nameUUIDFromBytes(guard.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)), "vigilant_guard"));
        }
    }

    public List<LethalAttempt> takeRetaliations() {
        var attempts = new ArrayList<LethalAttempt>();
        for (var retaliation : facts(Retaliation.class)) {
            if (retaliation.round() > session.round() || !consumed.add(retaliation)) continue;
            var candidates = session.playersBySeat().stream().filter(GamePlayer::alive)
                .map(GamePlayer::id).filter(retaliation.voters()::contains).toList();
            UUID target = candidates.isEmpty() ? null : session.random().choose(candidates);
            session.ledger().causalFact(session.factContext(), new RetaliationResolved(retaliation, target));
            if (target != null) attempts.add(new LethalAttempt(retaliation.source(), target, "vendetta_retaliation",
                net.methanium.veiled.game.death.AttackKind.ABILITY_KILL, LethalPolicy.NORMAL, retaliation.role()));
        }
        return attempts;
    }

    public boolean hasPendingRetaliation() {
        return facts(Retaliation.class).stream().anyMatch(retaliation -> !consumed.contains(retaliation)
            && retaliation.voters().stream().anyMatch(id -> session.player(id).alive()));
    }

    public static List<UUID> yesVoters(GameSession session, ExecutionRecord execution) {
        if (execution.nominationId() == null) return List.of();
        return session.ledger().votesInRound(execution.round()).stream()
            .filter(vote -> vote.nominationId() == execution.nominationId()).filter(VoteRecord::effectiveYes)
            .map(VoteRecord::voter).distinct().toList();
    }

    public UUID incomeDestination(UUID payer, int day) {
        if (!actual(payer, "pariah") || session.statuses().hasFlag(session.player(payer),
                net.methanium.veiled.game.status.StatusFlag.DUD_ABILITIES)) return payer;
        var others = session.playersBySeat().stream().filter(GamePlayer::alive).map(GamePlayer::id).filter(id -> !id.equals(payer)).toList();
        return others.isEmpty() ? payer : session.random(RandomDomain.ECONOMY).choose(others);
    }

    public void incomeTransferred(DailyIncomeTransferRecord fact) {
        session.ledger().causalFact(session.factContext(), fact);
        session.player(fact.payer()).knowledge().add(new KnowledgeEntry(ObservationType.COUNT_RESULT,
            InformationSubject.player(fact.recipient()), InformationValue.integer(fact.amount()), "pariah_income_sent", session.round(), session.phase()));
        session.player(fact.recipient()).knowledge().add(new KnowledgeEntry(ObservationType.COUNT_RESULT,
            InformationSubject.player(fact.payer()), InformationValue.integer(fact.amount()), "pariah_income_received", session.round(), session.phase()));
        session.views().publishAffected(Set.of(fact.payer(), fact.recipient()));
    }
}
