package net.methanium.veiled.game.knowledge.information.lunatic;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import java.nio.charset.StandardCharsets;
import java.util.*;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.content.core.roles.policies.InstigatorLeadership;
import net.methanium.veiled.game.history.information.KnowledgeGrantRecord;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;

/** Directed delivery and acquired identities have independent authorization and lifetimes. */
public final class LunaticObservationService {
    public record EpisodeStarted(LunaticEpisode episode) implements net.methanium.veiled.game.history.HistoryFact {}
    public record BindingCreated(ObservationBinding binding) implements net.methanium.veiled.game.history.HistoryFact {}
    public record BindingClosed(ObservationBinding binding, String reason) implements net.methanium.veiled.game.history.HistoryFact {}
    public record DecisionUpdated(LunaticDecisionSnapshot decision) implements net.methanium.veiled.game.history.HistoryFact {}
    private final GameSession session;
    private final LunaticPresentationService presentations;
    private final Map<UUID, LunaticEpisode> episodes = new LinkedHashMap<>();
    private final Map<LunaticEpisode, ObservationBinding> bindings = new LinkedHashMap<>();
    private final Set<UUID> closed = new HashSet<>();
    private final Map<LunaticDecisionKey, LunaticDecisionSnapshot> latest = new LinkedHashMap<>();
    private final Map<UUID, Map<LunaticDecisionKey, LunaticDecisionSnapshot>> inboxes = new LinkedHashMap<>();
    private final Map<UUID, Set<LunaticEpisode>> chairs = new LinkedHashMap<>();
    private final Map<UUID, Set<LunaticEpisode>> retired = new LinkedHashMap<>();
    private final Set<String> reports = new HashSet<>();

    public LunaticObservationService(GameSession session) {
        this.session = session;
        this.presentations = new LunaticPresentationService(session);
    }

    public void presentOtherStartingInstigatorAsLunatic() {
        var observer = InstigatorLeadership.startingLeader(session).orElse(null);
        if (observer == null) return;

        var subject = session.playersBySeat().stream()
            .filter(player -> player.role() != null && !player.id().equals(observer.id()))
            .filter(player -> player.role().startingDefinition().archetype() == RoleArchetype.INSTIGATOR)
            .findFirst().orElse(null);
        if (subject == null) return;

        for (var player : session.playersBySeat()) {
            if (!session.selectedRoles().actual(player.id(), "lunatic")) continue;
            var episode = episodes.get(player.id());
            var binding = bindings.get(episode);
            if (binding == null || closed.contains(binding.id()) || !binding.observerPlayerId().equals(observer.id())) {
                throw new IllegalStateException("Starting Lunatic observation binding is missing");
            }
            presentations.install(new LunaticPresentedIdentity(episode, observer.id(), subject.id()));
        }
    }

    public List<UUID> presentedLunaticPlayersFor(UUID viewer) {
        var result = new LinkedHashSet<>(knownIdentityPlayersFor(viewer));
        presentations.activeFor(viewer).map(LunaticPresentedIdentity::subject).ifPresent(result::add);
        return List.copyOf(result);
    }

    public LunaticEpisode start(GamePlayer player) {
        var episode = new LunaticEpisode(player.id(), player.roleGeneration());
        var previous = episodes.get(player.id());
        if (previous != null && !episode.equals(previous)) roleLeaving(player.id(), true);
        if (!episode.equals(episodes.put(player.id(), episode)))
            session.ledger().causalFact(session.factContext(), new EpisodeStarted(episode));
        return episode;
    }

    public void initialize() {
        var leader = InstigatorLeadership.startingLeader(session);
        for (var player : session.playersBySeat()) {
            if (!session.selectedRoles().actual(player.id(), "lunatic")) continue;
            bindDirect(start(player), leader.orElseThrow(() -> new IllegalArgumentException("Lunatic requires a starting Instigator")).id());
        }
        refreshIdentities();
        for (var player : session.playersBySeat()) {
            if (!session.selectedRoles().actual(player.id(), "lunatic")) continue;
            var claims = session.absentGoodRoles().requireBundle(AbsentGoodRoleReservations.startingPrimary(player.id()));
            session.absentGoodRoles().deliverPrimary(claims);
            session.playersBySeat().stream().filter(candidate -> session.selectedRoles().actual(candidate.id(), "hostage")).findFirst().ifPresent(hostage -> {
                session.apparentRoles().state(player.id()).hostage = hostage.id();
                var entry = new KnowledgeEntry(ObservationType.CUSTOM, InformationSubject.none(), InformationValue.player(hostage.id()),
                    "hostage_identity", session.round(), session.phase());
                player.knowledge().add(entry);
                session.ledger().knowledgeGrant(session.factContext(), new KnowledgeGrantRecord(player.id(), "hostage_identity", entry));
            });
        }
    }

    public ObservationBinding bindDirect(LunaticEpisode source, UUID observer) {
        if (!source.equals(episodes.get(source.playerId()))) throw new IllegalArgumentException("Inactive episode");
        session.player(observer);
        var existing = bindings.get(source);
        if (existing != null) {
            if (existing.observerPlayerId().equals(observer) && !closed.contains(existing.id())) return existing;
            throw new IllegalStateException("Episode already bound");
        }
        var binding = new ObservationBinding(UUID.randomUUID(), source, observer, session.round(), session.currentTick());
        bindings.put(source, binding);
        session.ledger().causalFact(session.factContext(), new BindingCreated(binding));
        return binding;
    }

    public void roleLeaving(UUID player, boolean preserveIncoming) {
        var source = episodes.remove(player);
        for (var binding : bindings.values()) {
            if ((binding.source().equals(source) || !preserveIncoming && binding.observerPlayerId().equals(player))
                    && closed.add(binding.id()))
                session.ledger().causalFact(session.factContext(), new BindingClosed(binding, "role_transition"));
        }
    }

    public void accepted(GamePlayer actor, AbilityInstance ability, NightDecisionState state, AbilityTarget target,
            boolean locked, DecisionOrigin origin) {
        if (ability.nature() != AbilityNature.APPARENT) return;
        var episode = episodes.get(actor.id());
        if (episode == null || episode.roleGeneration() != ability.roleGeneration()) return;
        var definition = ability.definition();
        var key = new LunaticDecisionKey(episode, session.round(), definition.id());
        var previous = latest.get(key);
        var badges = net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.killBadgeTargets(session, actor, definition.id(), target);
        var next = new LunaticDecisionSnapshot(key, definition.id(), definition.nameTranslationKey(),
            ActionPresentationRegistry.presentationIdForAbility(definition.id()), state, target, badges, locked, origin,
            previous == null ? 1 : previous.revision() + 1);
        if (next.sameInput(previous) && previous.locked() == locked) return;
        latest.put(key, next);
        session.ledger().causalFact(session.factContext(), new DecisionUpdated(next));
        var binding = bindings.get(episode);
        if (binding != null && !closed.contains(binding.id())) deliver(binding, next);
    }

    private void deliver(ObservationBinding binding, LunaticDecisionSnapshot next) {
        var observer = session.player(binding.observerPlayerId());
        if (!observer.alive()) return;
        var inbox = inboxes.computeIfAbsent(observer.id(), ignored -> new LinkedHashMap<>());
        var previous = inbox.put(next.key(), next);
        if (!next.sameInput(previous)) session.nightResponses().contentChanged(observer.id());
        if (next.locked() && reports.add(observer.id() + ":" + next.key())) {
            var entry = new KnowledgeEntry(ObservationType.CUSTOM, InformationSubject.player(next.key().source().playerId()),
                next.target() == null ? InformationValue.players(List.of()) : InformationValue.players(next.target().explicitPlayers()),
                "lunatic_fake_kill", next.key().round(), session.phase());
            observer.knowledge().add(entry);
            session.ledger().knowledgeGrant(session.factContext(), new KnowledgeGrantRecord(observer.id(), "lunatic_fake_kill", entry));
        }
        session.views().publish(observer.id());
    }

    public void revived(UUID viewer) {
        for (var binding : bindings.values()) {
            if (!binding.observerPlayerId().equals(viewer) || closed.contains(binding.id())) continue;
            latest.values().stream().filter(value -> value.key().source().equals(binding.source())
                && value.key().round() == session.round()).forEach(value -> deliver(binding, value));
        }
    }

    public List<LunaticDecisionSnapshot> deliveredDecisionsFor(UUID viewer, int round) {
        return inboxes.getOrDefault(viewer, Map.of()).values().stream().filter(value -> value.key().round() == round).toList();
    }

    public void retireIncomingForAcquisition(UUID viewer) {
        if (inboxes.remove(viewer) == null) return;
        session.nightResponses().contentChanged(viewer);
        session.views().publish(viewer);
    }

    public void beginNight() {
        latest.clear();
        inboxes.clear();
    }

    public void refreshIdentities() {
        session.apparentRoles().refreshTeams();
        for (var viewer : session.playersBySeat()) {
            if (viewer.role() == null) continue;
            var archetype = viewer.role().definition().archetype();
            if (archetype != RoleArchetype.INSTIGATOR && archetype != RoleArchetype.ACCOMPLICE
                    && !PerceivedTeamPolicy.isRevealedAccomplice(viewer)) continue;
            for (var episode : episodes.values()) {
                if (episode.playerId().equals(viewer.id()) || !chairs.computeIfAbsent(viewer.id(), ignored -> new LinkedHashSet<>()).add(episode)) continue;
                var entry = new KnowledgeEntry(ObservationType.PLAYER_ROLE, InformationSubject.player(episode.playerId()),
                    InformationValue.role("lunatic"), "lunatic_identity", session.round(), session.phase());
                var delivery = UUID.nameUUIDFromBytes((session.matchId().value() + ":chair:" + viewer.id() + ":" + episode).getBytes(StandardCharsets.UTF_8));
                viewer.knowledge().addOnce(delivery, entry);
                session.ledger().knowledgeGrant(session.factContext(), new KnowledgeGrantRecord(viewer.id(), "lunatic_identity", entry));
                session.views().publish(viewer.id());
            }
        }
    }

    public void retireIdentity(UUID viewer, LunaticEpisode episode) {
        retired.computeIfAbsent(viewer, ignored -> new HashSet<>()).add(episode);
        session.views().publish(viewer);
    }

    public List<UUID> knownIdentityPlayersFor(UUID viewer) {
        return chairs.getOrDefault(viewer, Set.of()).stream().filter(episode -> !episode.playerId().equals(viewer))
            .filter(episode -> !retired.getOrDefault(viewer, Set.of()).contains(episode)).map(LunaticEpisode::playerId).distinct().toList();
    }
}
