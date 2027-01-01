package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.game.mechanics.ability.target.SeatDirection;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.network.view.gameplay.participant.PendingPromptView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;

public final class DiagramInteractionController {
    /** A choice the server has just accepted, kept briefly so the table can name it. */
    public record Completed(String actionName, AbilityTargetData target) {}
    private static final int COMPLETED_TICKS = 100;
    private final ClientActionSink actions;
    private InteractionSource source;
    private TargetSpec targetSpec;
    private String presentationId;
    private String abilityId;
    private final LinkedHashSet<UUID> selectedPlayers = new LinkedHashSet<>();
    private final List<PlayerRoleGuess> guesses = new ArrayList<>();
    private UUID rolePlayer;
    private boolean rolePickerOpen;
    private boolean directionPickerOpen;
    private SeatDirection direction;
    private AbilityView activated;
    private MatchPhase sentPhase;
    private Completed completed;
    private int completedTicks;
    private ChoiceRequirement choiceRequirement = ChoiceRequirement.REQUIRED;
    private boolean existingDecision;
    private boolean readOnlyPrompt;
    private boolean passed;
    private AbilityTargetData confirmedTarget;
    private boolean poAttack;
    private PendingOperation pendingOperation;
    private int autoConfirmTicks;
    private PlayerGameView view;

    public DiagramInteractionController() { this(NetworkClientActionSink.INSTANCE); }
    DiagramInteractionController(ClientActionSink actions) { this.actions = java.util.Objects.requireNonNull(actions); }
    public void callEarlyEnd() {
        if (pendingSubmission()) return;
        reset();
        actions.callEarlyEnd();
    }
    public boolean active() { return source != null; }
    public UUID activeAbilityId() { return source instanceof InteractionSource.Ability ability ? ability.abilityInstance() : null; }
    public UUID activePromptId() { return source instanceof InteractionSource.Prompt prompt ? prompt.promptId() : null; }
    boolean optional() { return choiceRequirement == ChoiceRequirement.OPTIONAL; }
    boolean clearAvailable() { return !pendingSubmission() && (existingDecision || selectedCount() > 0); }
    public boolean rolePickerOpen() { return rolePickerOpen; }
    public boolean directionPickerOpen() { return directionPickerOpen; }
    public UUID rolePlayer() { return rolePlayer; }
    public SeatDirection direction() { return direction; }
    public Completed completed() { return completed; }
    public TargetSpec targetSpec() { return targetSpec; }
    public boolean pendingSubmission() { return pendingOperation != null; }
    public AbilityTargetData confirmedTarget() { return confirmedTarget; }
    /** True while the shown choice is exactly the one the server holds. */
    public boolean saved() {
        if (confirmedTarget == null || pendingSubmission()) return false;
        return switch (confirmedTarget.kind()) {
            case PLAYER, PLAYER_LIST, PLAYER_DIRECTION -> List.copyOf(selectedPlayers).equals(confirmedTarget.players());
            case PLAYER_ROLE_GUESS -> guesses.size() == 1 && confirmedTarget.players().equals(List.of(guesses.getFirst().player()))
                && guesses.getFirst().roleId().equals(confirmedTarget.roleId());
            case GUESS_LIST -> guesses.equals(confirmedTarget.guesses());
            case NONE, ROLE, TEXT -> true;
        };
    }
    public boolean acceptsInput() { return active() && !readOnlyPrompt && !pendingSubmission(); }
    public boolean automaticallySubmitsCompleteList() {
        return targetSpec != null && (targetSpec.kind() == TargetInputKind.PLAYER_LIST
            || targetSpec.kind() == TargetInputKind.GUESS_LIST) && targetSpec.maximumPlayers() == 2;
    }
    // Night choices stay editable until they lock. Every other choice of one player is final once sent.
    public boolean confirmsSinglePlayer() {
        return view != null && targetSpec != null && switch (targetSpec.kind()) {
                case PLAYER, PLAYER_ROLE_GUESS, PLAYER_DIRECTION -> true;
                case NONE, PLAYER_LIST, ROLE, GUESS_LIST, TEXT -> false;
            }
            && !(source instanceof InteractionSource.Ability && view.phase() == MatchPhase.NIGHT_SELECTION);
    }
    public int selectedCount() { return targetSpec != null && targetSpec.kind() == TargetInputKind.GUESS_LIST ? guesses.size() : selectedPlayers.size(); }
    public boolean canSubmit() {
        int count = selectedCount();
        return !readOnlyPrompt && targetSpec != null && count >= Math.max(poAttack ? 1 : 0, targetSpec.minimumPlayers())
            && count <= targetSpec.maximumPlayers()
            && (targetSpec.kind() != TargetInputKind.PLAYER_ROLE_GUESS || guesses.size() == 1)
            && (targetSpec.kind() != TargetInputKind.PLAYER_DIRECTION || direction != null)
            && selectedPlayers.stream().allMatch(this::playerAllowed)
            && guesses.stream().allMatch(guess -> playerAllowed(guess.player()) && roleAllowed(guess.roleId()));
    }
    public boolean hasGuess(UUID id) { return guesses.stream().anyMatch(guess -> guess.player().equals(id)); }
    public String guessedRole(UUID id) { return guesses.stream().filter(guess -> guess.player().equals(id)).map(PlayerRoleGuess::roleId).findFirst().orElse(null); }
    public void removeGuess(UUID id) {
        if (pendingSubmission()) return;
        if (guesses.removeIf(guess -> guess.player().equals(id)))
            net.methanium.veiled.client.onboarding.ClientOnboarding.selectorChanged(activeAbilityId(), true, automaticallySubmitsCompleteList());
        selectedPlayers.remove(id);
        if (id.equals(rolePlayer)) { rolePlayer = null; rolePickerOpen = false; }
    }

    public DiagramInteractionSnapshot snapshot() {
        if (!active()) return DiagramInteractionSnapshot.inactive();
        LinkedHashSet<UUID> players = new LinkedHashSet<>(selectedPlayers);
        guesses.stream().map(PlayerRoleGuess::player).forEach(players::add);
        AbilityTarget pending = pendingTarget();
        if (pending != null) {
            players.clear();
            AbilityTargetData pendingData = AbilityTargetData.from(pending);
            players.addAll(pendingData.players());
            pendingData.guesses().stream().map(PlayerRoleGuess::player).forEach(players::add);
        }
        UUID handle = source instanceof InteractionSource.Prompt prompt ? prompt.promptId() : activeAbilityId();
        return new DiagramInteractionSnapshot(true, source instanceof InteractionSource.Nomination,
            pendingSubmission(), readOnlyPrompt, targetSpec, Set.copyOf(players), rolePlayer, presentationId, List.copyOf(players), abilityId, handle,
            !players.isEmpty() && !readOnlyPrompt && !saved());
    }

    public void useAbility(AbilityView ability) {
        if (pendingSubmission()) return;
        if (ability.instanceId().equals(activeAbilityId()) && targetSpec != null
                && (targetSpec.kind() == TargetInputKind.PLAYER_LIST || targetSpec.kind() == TargetInputKind.GUESS_LIST)) {
            submitDraft();
        } else activate(ability);
    }
    public void activate(AbilityView ability) { activate(ability, true); }
    public void activate(AbilityView ability, boolean immediateInput) {
        reset();
        source = new InteractionSource.Ability(ability.instanceId());
        presentationId = ability.presentationId();
        abilityId = ability.id();
        activated = ability;
        targetSpec = ability.targetSpec();
        poAttack = "po_kill".equals(ability.id());
        choiceRequirement = ability.choiceRequirement();
        confirmedTarget = ability.selectedTarget();
        if (ability.selectedTarget() != null) { existingDecision = true; loadExisting(ability.selectedTarget()); }
        else if (ability.nightDecisionState() == net.methanium.veiled.game.mechanics.action.night.NightDecisionState.PASSED) {
            existingDecision = true;
            passed = true;
        }
        if (immediateInput) beginImmediateInputIfNeeded();
    }
    public void activate(PendingPromptView prompt) { activate(prompt, true); }
    public void activate(PendingPromptView prompt, boolean immediateInput) {
        reset();
        source = new InteractionSource.Prompt(prompt.promptId());
        presentationId = prompt.presentationId();
        abilityId = prompt.abilityId();
        updatePromptInput(prompt);
        if (readOnlyPrompt && prompt.progress() != null && prompt.progress().acceptedTarget() != null)
            loadExisting(prompt.progress().acceptedTarget());
        if (immediateInput && !readOnlyPrompt) beginImmediateInputIfNeeded();
    }
    private void updatePromptInput(PendingPromptView prompt) {
        targetSpec = prompt.targetSpec();
        choiceRequirement = prompt.choiceRequirement();
        readOnlyPrompt = !prompt.canAnswer();
    }

    public void activateNomination(TargetSpec spec) {
        reset();
        source = new InteractionSource.Nomination();
        presentationId = net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.NOMINATION_CANDIDATE;
        targetSpec = java.util.Objects.requireNonNull(spec);
    }
    void clickPlayer(UUID playerId) {
        if (!acceptsInput() || targetSpec == null) return;
        boolean removing = targetSpec.kind() == TargetInputKind.PLAYER_LIST && selectedPlayers.contains(playerId)
            || targetSpec.kind() == TargetInputKind.GUESS_LIST && hasGuess(playerId);
        if (!removing && !playerAllowed(playerId)) return;
        autoConfirmTicks = 0;
        switch (targetSpec.kind()) {
            case PLAYER -> {
                if (!confirmsSinglePlayer()) {
                    if (!existingDecision || !selectedPlayers.contains(playerId)) submit(new AbilityTarget.PlayerTarget(playerId));
                    return;
                }
                boolean removed = selectedPlayers.remove(playerId);
                selectedPlayers.clear();
                if (!removed) selectedPlayers.add(playerId);
            }
            case PLAYER_LIST -> {
                boolean changed = selectedPlayers.remove(playerId);
                if (!changed && selectedPlayers.size() < targetSpec.maximumPlayers()) changed = selectedPlayers.add(playerId);
                if (changed) net.methanium.veiled.client.onboarding.ClientOnboarding.selectorChanged(activeAbilityId(), false, automaticallySubmitsCompleteList());
                startAutoConfirmIfComplete();
            }
            case PLAYER_ROLE_GUESS -> { rolePlayer = playerId; rolePickerOpen = true; }
            case PLAYER_DIRECTION -> {
                selectedPlayers.clear();
                selectedPlayers.add(playerId);
                direction = null;
                directionPickerOpen = true;
            }
            case ROLE -> rolePickerOpen = true;
            case GUESS_LIST -> {
                if (hasGuess(playerId)) { removeGuess(playerId); return; }
                if (guesses.size() >= targetSpec.maximumPlayers()) return;
                rolePlayer = playerId; rolePickerOpen = true;
            }
            case NONE, TEXT -> { }
        }
    }
    /** True when an action could take this player as its next target. */
    public boolean canChoose(TargetSpec spec, boolean nomination, UUID playerId) {
        return view != null && view.players().stream().anyMatch(player -> player.id().equals(playerId)
            && ClientTargetEligibility.evaluate(view, spec, nomination, player).selectable());
    }
    /** Starts the open action with a player picked beforehand. A full list begins again with them. */
    public void choose(UUID playerId) {
        if (!acceptsInput() || !playerAllowed(playerId)) return;
        if ((targetSpec.kind() == TargetInputKind.PLAYER_LIST || targetSpec.kind() == TargetInputKind.GUESS_LIST)
                && selectedCount() >= targetSpec.maximumPlayers()) {
            selectedPlayers.clear();
            guesses.clear();
        }
        if (!snapshot().selected(playerId)) clickPlayer(playerId);
    }
    public void chooseRole(String roleId) {
        if (!rolePickerOpen || pendingSubmission() || !roleAllowed(roleId)) return;
        if (targetSpec.kind() == TargetInputKind.ROLE) {
            submit(new AbilityTarget.RoleTarget(roleId)); return;
        }
        if (rolePlayer == null || !playerAllowed(rolePlayer)) return;
        if (targetSpec.kind() == TargetInputKind.PLAYER_ROLE_GUESS) {
            if (confirmsSinglePlayer()) {
                draftGuess(new PlayerRoleGuess(rolePlayer, roleId));
                return;
            }
            submit(new AbilityTarget.PlayerRoleGuessTarget(rolePlayer, roleId)); return;
        }
        if (targetSpec.kind() != TargetInputKind.GUESS_LIST) return;
        if (!hasGuess(rolePlayer) && guesses.size() >= targetSpec.maximumPlayers()) return;
        guesses.removeIf(guess -> guess.player().equals(rolePlayer));
        guesses.add(new PlayerRoleGuess(rolePlayer, roleId));
        net.methanium.veiled.client.onboarding.ClientOnboarding.selectorChanged(activeAbilityId(), true, automaticallySubmitsCompleteList());
        rolePlayer = null; rolePickerOpen = false;
        startAutoConfirmIfComplete();
    }

    public void tick() {
        if (autoConfirmTicks > 0 && --autoConfirmTicks == 0) submitDraft();
        if (completedTicks > 0 && --completedTicks == 0) completed = null;
    }

    private void startAutoConfirmIfComplete() {
        if (automaticallySubmitsCompleteList() && selectedCount() == 2) autoConfirmTicks = 100;
    }
    private void draftGuess(PlayerRoleGuess guess) {
        selectedPlayers.clear();
        selectedPlayers.add(guess.player());
        guesses.clear();
        guesses.add(guess);
        rolePlayer = null;
        rolePickerOpen = false;
    }
    public void chooseDirection(SeatDirection direction) {
        if (!directionPickerOpen || selectedPlayers.size() != 1 || pendingSubmission()) return;
        if (confirmsSinglePlayer()) {
            this.direction = direction;
            directionPickerOpen = false;
        } else submit(new AbilityTarget.PlayerDirectionTarget(selectedPlayers.iterator().next(), direction));
    }
    public void submitDraft() {
        if (targetSpec == null || !canSubmit() || pendingSubmission()) return;
        AbilityTarget target = switch (targetSpec.kind()) {
            case PLAYER -> new AbilityTarget.PlayerTarget(selectedPlayers.iterator().next());
            case PLAYER_LIST -> new AbilityTarget.PlayerListTarget(List.copyOf(selectedPlayers));
            case GUESS_LIST -> new AbilityTarget.GuessListTarget(List.copyOf(guesses));
            case PLAYER_ROLE_GUESS -> new AbilityTarget.PlayerRoleGuessTarget(guesses.getFirst().player(), guesses.getFirst().roleId());
            case PLAYER_DIRECTION -> new AbilityTarget.PlayerDirectionTarget(selectedPlayers.iterator().next(), direction);
            default -> null;
        };
        if (target != null) submit(target);
    }
    public void pass() {
        if (readOnlyPrompt || pendingSubmission()) return;
        if (source instanceof InteractionSource.Ability ability) {
            if (passed) { clear(); return; }
            actions.passAbility(ability.abilityInstance());
            pendingOperation = new PendingOperation.Pass();
        } else if (source instanceof InteractionSource.Prompt prompt) {
            actions.skipPrompt(prompt.promptId());
            pendingOperation = new PendingOperation.Pass();
        }
        if (pendingOperation instanceof PendingOperation.Pass) {
            selectedPlayers.clear(); guesses.clear(); rolePlayer = null;
            rolePickerOpen = false; directionPickerOpen = false;
        }
    }
    public void charge() {
        if (!poAttack || targetSpec == null || targetSpec.kind() != TargetInputKind.PLAYER_LIST
                || targetSpec.minimumPlayers() != 0 || targetSpec.maximumPlayers() != 1 || pendingSubmission()) return;
        selectedPlayers.clear();
        submit(new AbilityTarget.PlayerListTarget(List.of()));
    }
    public void clear() {
        if (pendingSubmission() || !(source instanceof InteractionSource.Ability ability)) return;
        actions.clearDecision(ability.abilityInstance());
        pendingOperation = new PendingOperation.Clear();
    }
    public void cancelPicker() {
        if (pendingSubmission()) return;
        if (targetSpec == null || targetSpec.kind() == TargetInputKind.ROLE) { reset(); return; }
        rolePickerOpen = false;
        rolePlayer = null;
    }
    public void cancel() { if (!pendingSubmission()) reset(); }
    public void reconcile(PlayerGameView view) {
        this.view = view;
        if (source instanceof InteractionSource.Ability activeAbility) {
            AbilityView ability = view.abilities().stream().filter(value -> value.instanceId().equals(activeAbility.abilityInstance())).findFirst().orElse(null);
            var sent = pendingTarget();
            if (ability == null || ability.selectionLocked()) {
                // The last use can take the ability away together with the choice.
                boolean used = sent != null && (ability == null ? activated.usesRemaining() == 1 && view.phase() == sentPhase
                    : AbilityTargetData.from(sent).equals(ability.selectedTarget()));
                finish(used ? sent : null);
                return;
            }
            targetSpec = ability.targetSpec();
            choiceRequirement = ability.choiceRequirement();
            reconcileTargets();
            confirmedTarget = ability.selectedTarget();
            if (pendingOperation instanceof PendingOperation.Pass) {
                if (ability.nightDecisionState() == net.methanium.veiled.game.mechanics.action.night.NightDecisionState.PASSED
                        || !ability.availableNow()) reset();
                return;
            }
            if (pendingOperation instanceof PendingOperation.Clear) {
                boolean cleared = ability.selectedTarget() == null
                    && ability.nightDecisionState() != net.methanium.veiled.game.mechanics.action.night.NightDecisionState.SELECTED
                    && ability.nightDecisionState() != net.methanium.veiled.game.mechanics.action.night.NightDecisionState.PASSED;
                if (cleared) reset();
                return;
            }
            if (ability.nightDecisionState() == net.methanium.veiled.game.mechanics.action.night.NightDecisionState.PASSED) {
                reset();
                return;
            }
            AbilityTarget target = pendingTarget();
            if (target != null) {
                boolean accepted = AbilityTargetData.from(target).equals(ability.selectedTarget());
                if (accepted && ability.availableNow() && targetSpec.kind() == TargetInputKind.PLAYER
                        && view.phase() == MatchPhase.NIGHT_SELECTION) {
                    // An editable choice stays open so another seat can replace it.
                    pendingOperation = null;
                    existingDecision = true;
                    selectedPlayers.clear();
                    loadExisting(ability.selectedTarget());
                } else if (accepted || !ability.availableNow())
                    finish(accepted || view.phase() == sentPhase && ability.usesRemaining() < activated.usesRemaining() ? target : null);
                return;
            }
            if (!ability.availableNow()) reset();
            return;
        }
        if (source instanceof InteractionSource.Prompt activePrompt) {
            var prompt = view.prompts().stream().filter(value -> value.promptId().equals(activePrompt.promptId())).findFirst().orElse(null);
            if (prompt == null || (!prompt.canAnswer() && prompt.progress() == null)) { reset(); return; }
            updatePromptInput(prompt);
            if (prompt.progress() != null
                    && prompt.progress().state() != net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState.AWAITING_INPUT) {
                pendingOperation = null;
                confirmedTarget = prompt.progress().acceptedTarget();
                selectedPlayers.clear();
                guesses.clear();
                rolePlayer = null;
                rolePickerOpen = false;
                directionPickerOpen = false;
                autoConfirmTicks = 0;
                if (confirmedTarget != null) loadExisting(confirmedTarget);
            } else if (!readOnlyPrompt) reconcileTargets();
            return;
        }
        if (source instanceof InteractionSource.Nomination) {
            if (!pendingSubmission() && !view.nomination().available()) { reset(); return; }
            targetSpec = view.nomination().targetSpec();
            reconcileTargets();
        }
        AbilityTarget target = pendingTarget();
        if (source instanceof InteractionSource.Nomination && target instanceof AbilityTarget.PlayerTarget player
                && (player.playerId().equals(view.meeting().currentNominee()) || view.meeting().state() != MeetingState.DISCUSSION)) reset();
    }
    public void actionRejected(String action) {
        if (pendingOperation == null) {
            // The server sends a fresh view before the rejection, and that view may already lack the ability.
            if ("select_ability".equals(action)) { completed = null; completedTicks = 0; }
            return;
        }
        boolean applies = switch (source) {
            case InteractionSource.Ability ignored -> switch (pendingOperation) {
                case PendingOperation.Target ignoredTarget -> "select_ability".equals(action);
                case PendingOperation.Pass ignoredPass -> "pass_ability".equals(action);
                case PendingOperation.Clear ignoredClear -> "clear_ability_decision".equals(action);
            };
            case InteractionSource.Prompt ignored -> "answer_prompt".equals(action);
            case InteractionSource.Nomination ignored -> pendingOperation instanceof PendingOperation.Target
                && "nominate".equals(action);
            case null -> false;
        };
        if (!applies) return;
        if (source instanceof InteractionSource.Ability) {
            selectedPlayers.clear(); guesses.clear(); rolePlayer = null; direction = null;
            rolePickerOpen = false; directionPickerOpen = false;
            if (confirmedTarget != null) loadExisting(confirmedTarget);
            else if (confirmsSinglePlayer() && pendingOperation instanceof PendingOperation.Target target) restoreRejectedTarget(target.target());
        } else if (pendingOperation instanceof PendingOperation.Target target) restoreRejectedTarget(target.target());
        pendingOperation = null;
    }
    private void beginImmediateInputIfNeeded() {
        if (targetSpec == null) return;
        if (targetSpec.kind() == TargetInputKind.NONE) submit(new AbilityTarget.NoTarget());
        else if (targetSpec.kind() == TargetInputKind.ROLE) rolePickerOpen = true;
        else if ("councillor_veto".equals(abilityId) && targetSpec.kind() == TargetInputKind.PLAYER
                && view != null && view.meeting().boardOccupants().size() == 1) {
            selectedPlayers.add(view.meeting().boardOccupants().getFirst());
        }
    }
    private void submit(AbilityTarget target) {
        if (!acceptsInput()) return;
        if (!target.explicitPlayers().stream().allMatch(this::playerAllowed)) return;
        if (target instanceof AbilityTarget.RoleTarget role && !roleAllowed(role.roleId())) return;
        if (target instanceof AbilityTarget.PlayerRoleGuessTarget guess && !roleAllowed(guess.roleId())) return;
        if (target instanceof AbilityTarget.GuessListTarget list
                && !list.guesses().stream().allMatch(guess -> roleAllowed(guess.roleId()))) return;
        autoConfirmTicks = 0;
        switch (source) {
            case InteractionSource.Ability ability -> actions.selectAbility(ability.abilityInstance(), target);
            case InteractionSource.Prompt prompt -> actions.answerPrompt(prompt.promptId(), target);
            case InteractionSource.Nomination ignored -> { if (target instanceof AbilityTarget.PlayerTarget player) actions.nominate(player.playerId()); }
            case null -> { return; }
        }
        sentPhase = view == null ? null : view.phase();
        pendingOperation = new PendingOperation.Target(target); rolePlayer = null; rolePickerOpen = false; directionPickerOpen = false;
    }

    private boolean playerAllowed(UUID playerId) {
        return view == null || canChoose(targetSpec, source instanceof InteractionSource.Nomination, playerId);
    }

    private boolean roleAllowed(String roleId) {
        return roleId != null && (targetSpec.allowedRoleIds() == null || targetSpec.allowedRoleIds().contains(roleId));
    }

    private void reconcileTargets() {
        if (pendingSubmission()) return;
        boolean changed = selectedPlayers.removeIf(player -> !playerAllowed(player));
        changed |= guesses.removeIf(guess -> !playerAllowed(guess.player()) || !roleAllowed(guess.roleId()));
        if (rolePlayer != null && !playerAllowed(rolePlayer)) {
            rolePlayer = null;
            rolePickerOpen = false;
            changed = true;
        }
        if (selectedPlayers.isEmpty()) directionPickerOpen = false;
        if (selectedPlayers.isEmpty()) direction = null;
        if (changed || !canSubmit()) autoConfirmTicks = 0;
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
    private void finish(AbilityTarget accepted) {
        var name = activated.name();
        reset();
        if (accepted == null || accepted instanceof AbilityTarget.NoTarget) return;
        completed = new Completed(name, AbilityTargetData.from(accepted));
        completedTicks = COMPLETED_TICKS;
    }
    private void reset() {
        activated = null; direction = null; completed = null; completedTicks = 0;
        source = null; targetSpec = null; presentationId = null; abilityId = null; selectedPlayers.clear(); guesses.clear(); rolePlayer = null;
        rolePickerOpen = false; directionPickerOpen = false; existingDecision = false; passed = false; confirmedTarget = null; pendingOperation = null; poAttack = false;
        autoConfirmTicks = 0;
        readOnlyPrompt = false;
    }

    private AbilityTarget pendingTarget() {
        return pendingOperation instanceof PendingOperation.Target target ? target.target() : null;
    }

    private void restoreRejectedTarget(AbilityTarget target) {
        if (target instanceof AbilityTarget.PlayerTarget player) selectedPlayers.add(player.playerId());
        else if (target instanceof AbilityTarget.PlayerDirectionTarget choice) {
            selectedPlayers.add(choice.playerId());
            if (confirmsSinglePlayer()) direction = choice.direction(); else directionPickerOpen = true;
        } else if (target instanceof AbilityTarget.RoleTarget) rolePickerOpen = true;
        else if (target instanceof AbilityTarget.PlayerListTarget players) selectedPlayers.addAll(players.players());
        else if (target instanceof AbilityTarget.PlayerRoleGuessTarget guess && confirmsSinglePlayer())
            draftGuess(new PlayerRoleGuess(guess.player(), guess.roleId()));
        else if (target instanceof AbilityTarget.PlayerRoleGuessTarget guess) {
            guesses.removeIf(value -> value.player().equals(guess.player()));
            guesses.add(new PlayerRoleGuess(guess.player(), guess.roleId()));
            rolePlayer = guess.player(); rolePickerOpen = true;
        } else if (target instanceof AbilityTarget.GuessListTarget list) {
            guesses.clear(); guesses.addAll(list.guesses());
        }
    }

    private sealed interface PendingOperation {
        record Target(AbilityTarget target) implements PendingOperation {}
        record Pass() implements PendingOperation {}
        record Clear() implements PendingOperation {}
    }
}
