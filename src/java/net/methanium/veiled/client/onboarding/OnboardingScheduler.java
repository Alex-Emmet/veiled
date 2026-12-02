package net.methanium.veiled.client.onboarding;


import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.Minecraft;

final class OnboardingScheduler {
    enum Mode { AUTO, REPLAY }
    enum State { QUEUED, PRESENTING, WAITING_FOR_INTERACTION, INTERRUPTED, COMPLETED, DISMISSED, INVALIDATED }
    enum Completion { PRESENTED, VIEW_VISIBLE, INTERACTION_STATE_VISIBLE, OBSERVED_DECISION_STATE }
    enum Gate { READY, WAIT_FOR_SURFACE, WAIT_FOR_ORDERING, WAIT_FOR_SAFE_MOMENT, RETIRE_OCCURRENCE }
    enum Priority { REQUIRED_CHOICE, INTRODUCTION, CURRENT_ACTION, REFERENCE, CONTEXT }
    record StepDefinition(String clip, Completion completion) {}
    record Scope(ClientRoomSession.Token connection, UUID room, UUID match, UUID viewer) {}
    record Occurrence(Scope scope, int round, String topic, Object subject) {}
    record Candidate(Occurrence occurrence, StepDefinition step, Priority priority, int rank, Mode mode) {}
    record Presentation(long token, Candidate candidate, State state) {}

    private static final int MAX_CANDIDATES = 64;
    private final OnboardingRuntime runtime;

    OnboardingScheduler(OnboardingRuntime runtime) { this.runtime = runtime; }

    private final Map<Occurrence, Candidate> candidates = new LinkedHashMap<>();
    private final java.util.Set<Occurrence> deferred = new java.util.HashSet<>();
    private Presentation presentation;
    private long nextToken;

    void reconcile(PlayerGameView view, List<String> topics) {
        Scope scope = scope(view);
        var offered = new LinkedHashMap<Occurrence, Candidate>();
        for (int index = 0; index < topics.size(); index++) {
            String topic = topics.get(index);
            Occurrence occurrence = occurrence(scope, view, topic);
            offered.putIfAbsent(occurrence, new Candidate(occurrence, step(topic), priority(topic), index, Mode.AUTO));
        }
        candidates.clear();
        deferred.removeIf(key -> !key.scope().equals(scope) || key.round() != view.round());
        offered.values().stream().filter(candidate -> !deferred.contains(candidate.occurrence())).sorted(Comparator.comparing(Candidate::priority).thenComparingInt(Candidate::rank))
            .limit(MAX_CANDIDATES).forEach(candidate -> candidates.put(candidate.occurrence(), candidate));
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

    boolean current(long token, PlayerGameView view) {
        if (view == null || presentation == null || presentation.token() != token) return false;
        var captured = presentation.candidate().occurrence();
        return owns(captured.scope()) && captured.equals(occurrence(scope(view), view, captured.topic()))
            && runtime.triggers.relevant(captured.topic(), view);
    }

    boolean finish(long token, boolean dismissed) {
        if (!current(token, net.methanium.veiled.client.session.ClientGameState.view())) return false;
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

    boolean defer(long token) {
        if (!current(token, net.methanium.veiled.client.session.ClientGameState.view())) return false;
        if (deferred.size() >= MAX_CANDIDATES) deferred.clear();
        deferred.add(presentation.candidate().occurrence());
        return true;
    }

    void surfaceChanged() { deferred.clear(); }

    void clear() { candidates.clear(); deferred.clear(); cancel(); }

    private Gate gate(Candidate candidate, PlayerGameView view, Minecraft client) {
        if (!owns(candidate.occurrence().scope())) return Gate.RETIRE_OCCURRENCE;
        if (runtime.layoutDeferred.contains(candidate.step().clip()) || !runtime.triggers.relevant(candidate.step().clip(), view)) return Gate.WAIT_FOR_SURFACE;
        if (!OnboardingPolicy.visible(client) || !OnboardingPresentation.hasOutput(candidate.step().clip(), client))
            return Gate.WAIT_FOR_SAFE_MOMENT;
        String topic = candidate.step().clip();
        if (OnboardingPolicy.requiredInput(view) && !OnboardingPolicy.allowedDuringRequiredInput(topic))
            return Gate.WAIT_FOR_SAFE_MOMENT;
        if (topic.equals("night.open_inventory") && queuedRelevant("book.open", view)) return Gate.WAIT_FOR_ORDERING;
        if (OnboardingPolicy.needsInventoryIntroduction(topic) && queuedRelevant("inventory.seats", view)) return Gate.WAIT_FOR_ORDERING;
        return Gate.READY;
    }

    private boolean queuedRelevant(String topic, PlayerGameView view) {
        return candidates.values().stream().anyMatch(candidate -> candidate.step().clip().equals(topic)
            && runtime.triggers.relevant(topic, view));
    }

    boolean ready(String topic, PlayerGameView view, Minecraft client) {
        return candidates.values().stream().anyMatch(candidate -> candidate.step().clip().equals(topic)
            && gate(candidate, view, client) == Gate.READY);
    }

    private Scope scope(PlayerGameView view) { return new Scope(runtime.participant.connection, runtime.participant.roomEpoch, view.matchId(), view.selfId()); }
    private boolean owns(Scope scope) {
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        return scope.connection() != null && scope.connection().equals(ClientRoomSession.token())
            && scope.connection().equals(runtime.participant.connection) && java.util.Objects.equals(scope.room(), runtime.participant.roomEpoch)
            && java.util.Objects.equals(scope.room(), room == null ? null : room.roomEpoch())
            && (room == null || room.surface() == net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                && scope.match().equals(room.matchId()))
            && !net.methanium.veiled.client.session.ClientAudienceState.observing()
            && scope.match().equals(runtime.participant.match) && scope.viewer().equals(runtime.participant.viewer) && !runtime.participant.ended;
    }

    private Occurrence occurrence(Scope scope, PlayerGameView view, String topic) {
        var exposure = runtime.surfaces.current(topic);
        Object subject = switch (topic) {
            case "prompt.new" -> view.prompts().stream().filter(prompt -> prompt.canAnswer()).map(prompt -> prompt.promptId()).toList();
            case "vote.turn" -> view.meeting() == null ? null : view.meeting().currentNominee();
            case "document.read" -> runtime.exposures.physicalDocument == null ? null
                : List.of(runtime.exposures.physicalDocument.id(), runtime.exposures.physicalDocument.revision());
            default -> exposure != null ? exposure.subject() : topic.startsWith("target.") ? runtime.exposures.visibleTargetHandle
                : topic.startsWith("book.") || topic.startsWith("role.") || topic.startsWith("letter.") ? runtime.exposures.currentWorkspace : null;
        };
        return new Occurrence(scope, view.round(), topic, subject);
    }

    private StepDefinition step(String topic) {
        Completion completion = switch (topic) {
            case "book.open", "inventory.open", "night.open_inventory", "role.read" -> Completion.VIEW_VISIBLE;
            case "ability.find" -> runtime.anchors.current(OnboardingAnchors.Id.SELECTOR, Minecraft.getInstance().gui.screen()) != null
                ? Completion.VIEW_VISIBLE : Completion.PRESENTED;
            case "target.list", "target.list_auto", "target.guesses", "target.guesses_auto" -> Completion.INTERACTION_STATE_VISIBLE;
            default -> Completion.PRESENTED;
        };
        return new StepDefinition(topic, completion);
    }

    private static Priority priority(String topic) {
        if (topic.equals("vote.turn") || topic.equals("meeting.early_end") || topic.equals("prompt.new")) return Priority.REQUIRED_CHOICE;
        if (topic.equals("book.open") || topic.equals("inventory.seats")) return Priority.INTRODUCTION;
        if (topic.startsWith("target.") || topic.startsWith("ability.") || topic.equals("night.open_inventory")
                || topic.equals("meeting.arrive") || topic.equals("night.return_home")) return Priority.CURRENT_ACTION;
        if (topic.startsWith("role.") || topic.startsWith("team.") || topic.startsWith("book.")) return Priority.REFERENCE;
        return Priority.CONTEXT;
    }
}
