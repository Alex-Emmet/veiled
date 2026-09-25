package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.client.VeiledClientActions;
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
    private InteractionSource source;
    private TargetSpec targetSpec;
    private final LinkedHashSet<UUID> selectedPlayers = new LinkedHashSet<>();
    private final List<PlayerRoleGuess> guesses = new ArrayList<>();
    private UUID rolePlayer;
    private boolean rolePickerOpen;
    private ChoiceRequirement choiceRequirement = ChoiceRequirement.REQUIRED;
    private boolean existingDecision;

    boolean active() { return source != null; }
    UUID activeAbilityId() {
        return source instanceof InteractionSource.Ability ability ? ability.abilityInstance() : null;
    }
    UUID activePromptId() { return source instanceof InteractionSource.Prompt prompt ? prompt.promptId() : null; }
    boolean optional() { return choiceRequirement == ChoiceRequirement.OPTIONAL; }
    boolean clearAvailable() { return existingDecision || selectedCount() > 0; }
    boolean rolePickerOpen() { return rolePickerOpen; }
    UUID rolePlayer() { return rolePlayer; }
    TargetSpec targetSpec() { return targetSpec; }
    int selectedCount() { return targetSpec != null && targetSpec.kind() == TargetInputKind.GUESS_LIST
        ? guesses.size() : selectedPlayers.size(); }
    boolean canSubmit() {
        int count = selectedCount();
        return targetSpec != null && count >= targetSpec.minimumPlayers() && count <= targetSpec.maximumPlayers();
    }

    void activate(AbilityView ability) {
        reset();
        source = new InteractionSource.Ability(ability.instanceId());
        targetSpec = ability.targetSpec();
        choiceRequirement = ability.choiceRequirement();
        if (ability.selectedTarget() != null) {
            existingDecision = true;
            loadExisting(ability.selectedTarget());
        } else if (ability.nightDecisionState() == net.methanium.veiled.game.action.NightDecisionState.PASSED) {
            existingDecision = true;
        }
        if (targetSpec.kind() == TargetInputKind.NONE) {
            submit(new AbilityTarget.NoTarget());
            reset();
        }
    }

    void activate(PendingPromptView prompt) {
        reset();
        source = new InteractionSource.Prompt(prompt.promptId());
        targetSpec = prompt.targetSpec();
        choiceRequirement = prompt.choiceRequirement();
    }

    void activateNomination() {
        reset();
        source = new InteractionSource.Nomination();
        targetSpec = TargetSpec.player(true, true);
    }

    void clickPlayer(UUID playerId) {
        if (!active() || targetSpec == null) return;
        switch (targetSpec.kind()) {
            case PLAYER -> {
                submit(new AbilityTarget.PlayerTarget(playerId));
                reset();
            }
            case PLAYER_LIST -> {
                if (!selectedPlayers.remove(playerId) && selectedPlayers.size() < targetSpec.maximumPlayers()) {
                    selectedPlayers.add(playerId);
                }
            }
            case PLAYER_ROLE_GUESS, GUESS_LIST -> {
                rolePlayer = playerId;
                rolePickerOpen = true;
            }
            case NONE, TEXT -> { }
        }
    }

    void chooseRole(String roleId) {
        if (!rolePickerOpen || rolePlayer == null) return;
        if (targetSpec.kind() == TargetInputKind.PLAYER_ROLE_GUESS) {
            submit(new AbilityTarget.PlayerRoleGuessTarget(rolePlayer, roleId));
            reset();
            return;
        }
        guesses.removeIf(guess -> guess.player().equals(rolePlayer));
        guesses.add(new PlayerRoleGuess(rolePlayer, roleId));
        rolePlayer = null;
        rolePickerOpen = false;
    }

    void submitDraft() {
        if (targetSpec == null || !canSubmit()) return;
        AbilityTarget target = switch (targetSpec.kind()) {
            case PLAYER_LIST -> new AbilityTarget.PlayerListTarget(List.copyOf(selectedPlayers));
            case GUESS_LIST -> new AbilityTarget.GuessListTarget(List.copyOf(guesses));
            default -> null;
        };
        if (target != null) {
            submit(target);
            reset();
        }
    }

    void pass() {
        if (source instanceof InteractionSource.Ability ability) VeiledClientActions.passAbility(ability.abilityInstance());
        else if (source instanceof InteractionSource.Prompt prompt) VeiledClientActions.skipPrompt(prompt.promptId());
        reset();
    }

    void clear() {
        if (source instanceof InteractionSource.Ability ability) VeiledClientActions.clearDecision(ability.abilityInstance());
        selectedPlayers.clear();
        guesses.clear();
        existingDecision = false;
        rolePlayer = null;
        rolePickerOpen = false;
    }

    void cancel() { reset(); }

    void reconcile(PlayerGameView view) {
        if (source instanceof InteractionSource.Ability activeAbility) {
            AbilityView ability = view.abilities().stream()
                .filter(value -> value.instanceId().equals(activeAbility.abilityInstance())).findFirst().orElse(null);
            if (ability == null || (!ability.availableNow() && ability.selectedTarget() == null)) reset();
        } else if (source instanceof InteractionSource.Prompt activePrompt
                && view.prompts().stream().noneMatch(prompt -> prompt.promptId().equals(activePrompt.promptId()) && prompt.canAnswer())) {
            reset();
        }
    }

    private void submit(AbilityTarget target) {
        switch (source) {
            case InteractionSource.Ability ability -> VeiledClientActions.selectAbility(ability.abilityInstance(), target);
            case InteractionSource.Prompt prompt -> VeiledClientActions.answerPrompt(prompt.promptId(), target);
            case InteractionSource.Nomination ignored -> {
                if (target instanceof AbilityTarget.PlayerTarget player) VeiledClientActions.nominate(player.playerId());
            }
            case null -> { }
        }
    }

    private void loadExisting(AbilityTargetData selected) {
        switch (selected.kind()) {
            case PLAYER, PLAYER_LIST -> selectedPlayers.addAll(selected.players());
            case PLAYER_ROLE_GUESS -> {
                if (!selected.players().isEmpty() && selected.roleId() != null) {
                    guesses.add(new PlayerRoleGuess(selected.players().getFirst(), selected.roleId()));
                }
            }
            case GUESS_LIST -> guesses.addAll(selected.guesses());
            case NONE, TEXT -> { }
        }
    }

    private void reset() {
        source = null;
        targetSpec = null;
        selectedPlayers.clear();
        guesses.clear();
        rolePlayer = null;
        rolePickerOpen = false;
        existingDecision = false;
    }
}
