package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.PlayerRoleGuess;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.network.view.AbilityTargetData;
import net.methanium.veiled.network.view.AbilityView;
import net.methanium.veiled.network.view.PendingPromptView;
import net.methanium.veiled.network.view.PlayerGameView;

final class DiagramInteractionController {
    private final ClientActionSink actions;
    private InteractionSource source;
    private TargetSpec targetSpec;
    private String presentationId;
    private final LinkedHashSet<UUID> selectedPlayers = new LinkedHashSet<>();
    private final List<PlayerRoleGuess> guesses = new ArrayList<>();
    private UUID rolePlayer;
    private boolean rolePickerOpen;
    private boolean directionPickerOpen;
    private ChoiceRequirement choiceRequirement = ChoiceRequirement.REQUIRED;
    private boolean existingDecision;
    private AbilityTarget pendingTarget;

    DiagramInteractionController() { this(NetworkClientActionSink.INSTANCE); }
    DiagramInteractionController(ClientActionSink actions) { this.actions = java.util.Objects.requireNonNull(actions); }
    void callEarlyEnd() {
        if (pendingTarget != null) return;
        reset();
        actions.callEarlyEnd();
    }
    boolean active() { return source != null; }
    UUID activeAbilityId() { return source instanceof InteractionSource.Ability ability ? ability.abilityInstance() : null; }
    UUID activePromptId() { return source instanceof InteractionSource.Prompt prompt ? prompt.promptId() : null; }
    boolean optional() { return choiceRequirement == ChoiceRequirement.OPTIONAL; }
    boolean clearAvailable() { return pendingTarget == null && (existingDecision || selectedCount() > 0); }
    boolean rolePickerOpen() { return rolePickerOpen; }
    boolean directionPickerOpen() { return directionPickerOpen; }
    UUID rolePlayer() { return rolePlayer; }
    TargetSpec targetSpec() { return targetSpec; }
    boolean pendingSubmission() { return pendingTarget != null; }
    int selectedCount() { return targetSpec != null && targetSpec.kind() == TargetInputKind.GUESS_LIST ? guesses.size() : selectedPlayers.size(); }
    boolean canSubmit() {
        int count = selectedCount();
        return targetSpec != null && count >= targetSpec.minimumPlayers() && count <= targetSpec.maximumPlayers();
    }
    boolean hasGuess(UUID id) { return guesses.stream().anyMatch(guess -> guess.player().equals(id)); }
    String guessedRole(UUID id) { return guesses.stream().filter(guess -> guess.player().equals(id)).map(PlayerRoleGuess::roleId).findFirst().orElse(null); }
    void removeGuess(UUID id) {
        if (pendingTarget != null) return;
        guesses.removeIf(guess -> guess.player().equals(id));
        if (id.equals(rolePlayer)) { rolePlayer = null; rolePickerOpen = false; }
    }

    DiagramInteractionSnapshot snapshot() {
        if (!active()) return DiagramInteractionSnapshot.inactive();
        LinkedHashSet<UUID> players = new LinkedHashSet<>(selectedPlayers);
        guesses.stream().map(PlayerRoleGuess::player).forEach(players::add);
        if (pendingTarget != null) {
            AbilityTargetData pending = AbilityTargetData.from(pendingTarget);
            players.addAll(pending.players());
            pending.guesses().stream().map(PlayerRoleGuess::player).forEach(players::add);
        }
        return new DiagramInteractionSnapshot(true, source instanceof InteractionSource.Nomination,
            pendingSubmission(), targetSpec, Set.copyOf(players), rolePlayer, presentationId);
    }

    void activate(AbilityView ability) {
        reset();
        source = new InteractionSource.Ability(ability.instanceId());
        presentationId = ability.presentationId();
        targetSpec = ability.targetSpec();
        choiceRequirement = ability.choiceRequirement();
        if (ability.selectedTarget() != null) { existingDecision = true; loadExisting(ability.selectedTarget()); }
        else if (ability.nightDecisionState() == net.methanium.veiled.game.action.NightDecisionState.PASSED) existingDecision = true;
        if (existingDecision && ability.nightDecisionState() != net.methanium.veiled.game.action.NightDecisionState.NOT_APPLICABLE) {
            actions.clearDecision(ability.instanceId());
            existingDecision = false;
        }
        beginImmediateInputIfNeeded();
    }
    void activate(PendingPromptView prompt) {
        reset();
        source = new InteractionSource.Prompt(prompt.promptId());
        presentationId = prompt.presentationId();
        targetSpec = prompt.targetSpec();
        choiceRequirement = prompt.choiceRequirement();
        beginImmediateInputIfNeeded();
    }
    void activateNomination(TargetSpec spec) {
        reset();
        source = new InteractionSource.Nomination();
        presentationId = net.methanium.veiled.game.presentation.ActionPresentationRegistry.NOMINATION_CANDIDATE;
        targetSpec = java.util.Objects.requireNonNull(spec);
    }
    void clickPlayer(UUID playerId) {
        if (!active() || targetSpec == null || pendingTarget != null) return;
        switch (targetSpec.kind()) {
            case PLAYER -> submit(new AbilityTarget.PlayerTarget(playerId));
            case PLAYER_LIST -> {
                if (!selectedPlayers.remove(playerId) && selectedPlayers.size() < targetSpec.maximumPlayers()) selectedPlayers.add(playerId);
            }
            case PLAYER_ROLE_GUESS -> { rolePlayer = playerId; rolePickerOpen = true; }
            case PLAYER_DIRECTION -> {
                selectedPlayers.clear();
                selectedPlayers.add(playerId);
                directionPickerOpen = true;
            }
            case ROLE -> rolePickerOpen = true;
            case GUESS_LIST -> {
                boolean selected = hasGuess(playerId);
                if (!selected && guesses.size() >= targetSpec.maximumPlayers()) return;
                rolePlayer = playerId; rolePickerOpen = true;
            }
            case NONE, TEXT -> { }
        }
    }
    void chooseRole(String roleId) {
        if (!rolePickerOpen || pendingTarget != null) return;
        if (targetSpec.kind() == TargetInputKind.ROLE) {
            submit(new AbilityTarget.RoleTarget(roleId)); return;
        }
        if (rolePlayer == null) return;
        if (targetSpec.kind() == TargetInputKind.PLAYER_ROLE_GUESS) {
            submit(new AbilityTarget.PlayerRoleGuessTarget(rolePlayer, roleId)); return;
        }
        if (targetSpec.kind() != TargetInputKind.GUESS_LIST) return;
        if (!hasGuess(rolePlayer) && guesses.size() >= targetSpec.maximumPlayers()) return;
        guesses.removeIf(guess -> guess.player().equals(rolePlayer));
        guesses.add(new PlayerRoleGuess(rolePlayer, roleId));
        rolePlayer = null; rolePickerOpen = false;
    }
    void chooseDirection(net.methanium.veiled.game.ability.SeatDirection direction) {
        if (!directionPickerOpen || selectedPlayers.size() != 1 || pendingTarget != null) return;
        submit(new AbilityTarget.PlayerDirectionTarget(selectedPlayers.iterator().next(), direction));
    }
    void submitDraft() {
        if (targetSpec == null || !canSubmit() || pendingTarget != null) return;
        AbilityTarget target = switch (targetSpec.kind()) {
            case PLAYER_LIST -> new AbilityTarget.PlayerListTarget(List.copyOf(selectedPlayers));
            case GUESS_LIST -> new AbilityTarget.GuessListTarget(List.copyOf(guesses));
            default -> null;
        };
        if (target != null) submit(target);
    }
    void pass() {
        if (pendingTarget != null) return;
        if (source instanceof InteractionSource.Ability ability) actions.passAbility(ability.abilityInstance());
        else if (source instanceof InteractionSource.Prompt prompt) actions.skipPrompt(prompt.promptId());
        reset();
    }
    void clear() {
        if (pendingTarget != null) return;
        if (source instanceof InteractionSource.Ability ability) actions.clearDecision(ability.abilityInstance());
        selectedPlayers.clear(); guesses.clear(); existingDecision = false; rolePlayer = null; rolePickerOpen = false; directionPickerOpen = false;
    }
    void cancel() { if (pendingTarget == null) reset(); }
    void reconcile(PlayerGameView view) {
        if (source instanceof InteractionSource.Ability activeAbility) {
            AbilityView ability = view.abilities().stream().filter(value -> value.instanceId().equals(activeAbility.abilityInstance())).findFirst().orElse(null);
            if (ability == null) { reset(); return; }
            if (pendingTarget != null) {
                if (AbilityTargetData.from(pendingTarget).equals(ability.selectedTarget()) || !ability.availableNow()) reset();
                return;
            }
            if (!ability.availableNow()) reset();
            return;
        }
        if (source instanceof InteractionSource.Prompt activePrompt) {
            boolean answerable = view.prompts().stream().anyMatch(prompt -> prompt.promptId().equals(activePrompt.promptId()) && prompt.canAnswer());
            if (!answerable) reset();
            return;
        }
        if (source instanceof InteractionSource.Nomination && pendingTarget instanceof AbilityTarget.PlayerTarget player
                && (player.playerId().equals(view.meeting().currentNominee()) || view.meeting().state() != MeetingState.DISCUSSION)) reset();
    }
    void actionRejected(String action) {
        if (pendingTarget == null) return;
        boolean applies = switch (source) {
            case InteractionSource.Ability ignored -> "select_ability".equals(action);
            case InteractionSource.Prompt ignored -> "answer_prompt".equals(action);
            case InteractionSource.Nomination ignored -> "nominate".equals(action);
            case null -> false;
        };
        if (!applies) return;
        if (pendingTarget instanceof AbilityTarget.PlayerTarget player) selectedPlayers.add(player.playerId());
        else if (pendingTarget instanceof AbilityTarget.PlayerDirectionTarget choice) {
            selectedPlayers.add(choice.playerId()); directionPickerOpen = true;
        }
        else if (pendingTarget instanceof AbilityTarget.RoleTarget) rolePickerOpen = true;
        else if (pendingTarget instanceof AbilityTarget.PlayerListTarget players) selectedPlayers.addAll(players.players());
        else if (pendingTarget instanceof AbilityTarget.PlayerRoleGuessTarget guess) {
            guesses.removeIf(value -> value.player().equals(guess.player()));
            guesses.add(new PlayerRoleGuess(guess.player(), guess.roleId()));
            rolePlayer = guess.player();
            rolePickerOpen = true;
        } else if (pendingTarget instanceof AbilityTarget.GuessListTarget list) {
            guesses.clear();
            guesses.addAll(list.guesses());
        }
        pendingTarget = null;
    }
    private void beginImmediateInputIfNeeded() {
        if (targetSpec == null) return;
        if (targetSpec.kind() == TargetInputKind.NONE) submit(new AbilityTarget.NoTarget());
        else if (targetSpec.kind() == TargetInputKind.ROLE) rolePickerOpen = true;
    }
    private void submit(AbilityTarget target) {
        if (pendingTarget != null) return;
        switch (source) {
            case InteractionSource.Ability ability -> actions.selectAbility(ability.abilityInstance(), target);
            case InteractionSource.Prompt prompt -> actions.answerPrompt(prompt.promptId(), target);
            case InteractionSource.Nomination ignored -> { if (target instanceof AbilityTarget.PlayerTarget player) actions.nominate(player.playerId()); }
            case null -> { return; }
        }
        pendingTarget = target; rolePlayer = null; rolePickerOpen = false; directionPickerOpen = false;
    }
    private void loadExisting(AbilityTargetData selected) {
        switch (selected.kind()) {
            case PLAYER, PLAYER_LIST -> selectedPlayers.addAll(selected.players());
            case PLAYER_ROLE_GUESS -> { if (!selected.players().isEmpty() && selected.roleId() != null) guesses.add(new PlayerRoleGuess(selected.players().getFirst(), selected.roleId())); }
            case GUESS_LIST -> guesses.addAll(selected.guesses());
            case PLAYER_DIRECTION -> selectedPlayers.addAll(selected.players());
            case ROLE -> { }
            case NONE, TEXT -> { }
        }
    }
    private void reset() {
        source = null; targetSpec = null; presentationId = null; selectedPlayers.clear(); guesses.clear(); rolePlayer = null;
        rolePickerOpen = false; directionPickerOpen = false; existingDecision = false; pendingTarget = null;
    }
}
