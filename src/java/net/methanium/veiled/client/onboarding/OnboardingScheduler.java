package net.methanium.veiled.client.onboarding;

import static net.methanium.veiled.client.onboarding.OnboardingExposure.*;
import static net.methanium.veiled.client.onboarding.OnboardingMatchContext.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.client.session.ClientNightInput;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.Minecraft;

final class OnboardingScheduler {
    enum Mode { AUTO, REPLAY }
    enum State { QUEUED, PRESENTING, WAITING_FOR_INTERACTION, INTERRUPTED, COMPLETED, DISMISSED, INVALIDATED }
    enum Completion { PRESENTED, VIEW_VISIBLE, INTERACTION_STATE_VISIBLE, OBSERVED_DECISION_STATE }
    enum Gate { READY, WAIT_FOR_SURFACE, WAIT_FOR_ORDERING, WAIT_FOR_SAFE_MOMENT, RETIRE_OCCURRENCE }
    enum Priority { REQUIRED_CHOICE, CURRENT_ACTION, REFERENCE, CONTEXT }
    record TopicVersion(String id, int version) {}
    record StepDefinition(String clip, TopicVersion coverage, Completion completion) {}
    record Scope(ClientRoomSession.Token connection, UUID room, UUID match, UUID viewer) {}
    record Occurrence(Scope scope, int round, String topic, Object subject) {}
    record Candidate(Occurrence occurrence, StepDefinition step, Priority priority, int rank, Mode mode) {}
    record Presentation(long token, Candidate candidate, State state) {}

    private static final int MAX_CANDIDATES = 64;
    private final Map<Occurrence, Candidate> candidates = new LinkedHashMap<>();
    private Presentation presentation;
    private long nextToken;

    void reconcile(PlayerGameView view, List<String> topics) {
        Scope scope = scope(view);
        var offered = new java.util.HashSet<Occurrence>();
        for (int index = 0; index < topics.size(); index++) {
            String topic = topics.get(index);
            Occurrence occurrence = occurrence(scope, view, topic);
            offered.add(occurrence);
            if (candidates.size() < MAX_CANDIDATES || candidates.containsKey(occurrence))
                candidates.put(occurrence, new Candidate(occurrence, step(topic), priority(topic), index, Mode.AUTO));
        }
        candidates.keySet().removeIf(key -> !key.scope().equals(scope) || key.round() != view.round() || !offered.contains(key));
    }

    String next(PlayerGameView view, Minecraft client) {
        var ordered = new ArrayList<>(candidates.values());
        ordered.sort(Comparator.comparing(Candidate::priority).thenComparingInt(Candidate::rank));
        for (var candidate : ordered) {
            switch (gate(candidate, view, client)) {
                case READY -> { return candidate.step().clip(); }
                case RETIRE_OCCURRENCE -> candidates.remove(candidate.occurrence());
                case WAIT_FOR_SURFACE, WAIT_FOR_ORDERING, WAIT_FOR_SAFE_MOMENT -> { }
            }
        }
        return null;
    }

    long start(PlayerGameView view, String topic, Mode mode) {
        Scope scope = scope(view);
        Occurrence occurrence = occurrence(scope, view, topic);
        var candidate = candidates.remove(occurrence);
        if (candidate == null || mode == Mode.REPLAY)
            candidate = new Candidate(occurrence, step(topic), priority(topic), 0, mode);
        presentation = new Presentation(++nextToken, candidate, State.PRESENTING);
        return nextToken;
    }

    boolean finish(long token, boolean dismissed) {
        if (presentation == null || presentation.token() != token || !owns(presentation.candidate().occurrence().scope())) return false;
        presentation = new Presentation(token, presentation.candidate(), dismissed ? State.DISMISSED : State.COMPLETED);
        return true;
    }

    void waitForInteraction(long token) {
        if (presentation != null && presentation.token() == token && owns(presentation.candidate().occurrence().scope()))
            presentation = new Presentation(token, presentation.candidate(), State.WAITING_FOR_INTERACTION);
    }

    boolean waitsForInteraction(long token) {
        return presentation != null && presentation.token() == token
            && presentation.candidate().step().completion() != Completion.PRESENTED;
    }

    void cancel() {
        if (presentation != null) presentation = new Presentation(presentation.token(), presentation.candidate(), State.INTERRUPTED);
        presentation = null;
    }

    void clear() { candidates.clear(); cancel(); }

    private Gate gate(Candidate candidate, PlayerGameView view, Minecraft client) {
        if (!owns(candidate.occurrence().scope())) return Gate.RETIRE_OCCURRENCE;
        if (!OnboardingTriggers.relevant(candidate.step().clip(), view)) return Gate.WAIT_FOR_SURFACE;
        if (client.gui.overlay() != null || !client.getWindow().isFocused() || client.getWindow().isIconified()) return Gate.WAIT_FOR_SAFE_MOMENT;
        boolean required = ClientNightInput.from(view).hasRequiredChoice() || view.prompts().stream().anyMatch(prompt -> prompt.canAnswer());
        String topic = candidate.step().clip();
        if (required && !topic.equals("prompt.new") && !topic.equals("ability.find") && !topic.equals("ability.agreement")
                && !topic.equals("night.open_inventory") && !topic.startsWith("target.")) return Gate.WAIT_FOR_SAFE_MOMENT;
        if (!required && (topic.startsWith("ability.") || topic.startsWith("target."))
                && candidates.values().stream().anyMatch(other -> other.step().clip().equals("inventory.seats")
                    && OnboardingTriggers.relevant("inventory.seats", view))) return Gate.WAIT_FOR_ORDERING;
        return Gate.READY;
    }

    private static Scope scope(PlayerGameView view) { return new Scope(connection, roomEpoch, view.matchId(), view.selfId()); }
    private static boolean owns(Scope scope) {
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        return scope.connection() != null && scope.connection().equals(ClientRoomSession.token())
            && scope.connection().equals(connection) && java.util.Objects.equals(scope.room(), roomEpoch)
            && java.util.Objects.equals(scope.room(), room == null ? null : room.roomEpoch())
            && (room == null || room.surface() == net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                && scope.match().equals(room.matchId()))
            && !net.methanium.veiled.client.session.ClientAudienceState.observing()
            && scope.match().equals(match) && scope.viewer().equals(viewer) && !ended;
    }

    private static Occurrence occurrence(Scope scope, PlayerGameView view, String topic) {
        Object subject = topic.startsWith("target.") ? visibleTargetHandle
            : topic.equals("document.read") && physicalDocument != null ? physicalDocument.id()
            : topic.startsWith("book.") || topic.startsWith("role.") || topic.startsWith("letter.") ? currentWorkspace : null;
        return new Occurrence(scope, view.round(), topic, subject);
    }

    private static StepDefinition step(String topic) {
        Completion completion = switch (topic) {
            case "book.open", "inventory.open", "night.open_inventory", "role.read" -> Completion.VIEW_VISIBLE;
            case "ability.find" -> OnboardingAnchors.navigationTarget != null
                    && OnboardingAnchors.navigationScreen == Minecraft.getInstance().gui.screen()
                    && tickCount - OnboardingAnchors.navigationTick <= 2 ? Completion.VIEW_VISIBLE : Completion.PRESENTED;
            case "target.list", "target.list_auto", "target.guesses", "target.guesses_auto" -> Completion.INTERACTION_STATE_VISIBLE;
            default -> Completion.PRESENTED;
        };
        String coverage = topic.equals("night.open_inventory") ? "inventory.open" : topic;
        return new StepDefinition(topic, new TopicVersion(coverage, 1), completion);
    }

    private static Priority priority(String topic) {
        if (topic.equals("vote.turn") || topic.equals("prompt.new")) return Priority.REQUIRED_CHOICE;
        if (topic.startsWith("target.") || topic.startsWith("ability.") || topic.equals("night.open_inventory")
                || topic.equals("meeting.arrive") || topic.equals("night.return_home")) return Priority.CURRENT_ACTION;
        if (topic.startsWith("role.") || topic.startsWith("team.") || topic.startsWith("book.")) return Priority.REFERENCE;
        return Priority.CONTEXT;
    }
}
