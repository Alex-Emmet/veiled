package net.methanium.veiled.game.prompt;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.runtime.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.mechanics.prompt.PromptService;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.game.session.error.GameRuleException;

class PromptServiceTest {
    private GameSession session;
    private GamePlayer owner;
    private GamePlayer target;
    private AbilityInstance ability;

    @BeforeEach
    void setup() {
        session = session();
        owner = session.players().getFirst();
        target = session.players().get(1);
        PlayerTestAccess.setRole(owner, new RoleInstance(role("owner")));
        PlayerTestAccess.setRole(target, new RoleInstance(role("target")));
        ability = new AbilityInstance(ability(ActionVisibility.PUBLIC, ChoiceRequirement.OPTIONAL, net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies.SKIP));
        PlayerTestAccess.addAbility(owner, ability);
    }

    @Test
    void ownerAnswerCreatesPublicAction() {
        PromptService prompts = session.prompts();
        UUID answered = UUID.randomUUID();
        prompts.openBatch(List.of(
            prompt(answered),
            prompt(UUID.randomUUID())
        ));

        assertThrows(GameRuleException.class, () -> prompts.answer(
            target.id(), answered, new AbilityTarget.PlayerTarget(target.id())));

        prompts.answer(owner.id(), answered, new AbilityTarget.PlayerTarget(target.id()));
        prompts.answer(owner.id(), prompts.pending().stream()
            .filter(prompt -> !prompt.promptId().equals(answered)).findFirst().orElseThrow().promptId(),
            new AbilityTarget.PlayerTarget(target.id()));
        assertFalse(prompts.hasPending());

        assertEquals(2, session.ledger().publicActions().size());
        var selected = (AbilityTarget.PlayerTarget) session.ledger().publicActions().getFirst().target();
        assertEquals(target.id(), selected.playerId());
    }

    @Test
    void requiredPromptRejectsSkip() {
        useRequiredAbility(PromptTimeoutPolicies.WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE);
        UUID promptId = UUID.randomUUID();
        session.prompts().openBatch(List.of(prompt(promptId)));

        assertThrows(GameRuleException.class, () -> session.prompts().skip(owner.id(), promptId));
    }

    @Test
    void optionalPromptSkipCreatesNoAction() {
        useOptionalAbility(PromptTimeoutPolicies.SKIP);
        UUID promptId = UUID.randomUUID();
        session.prompts().openBatch(List.of(prompt(promptId)));

        session.prompts().skip(owner.id(), promptId);
        assertFalse(session.prompts().hasPending());

        assertEquals(0, session.ledger().publicActions().size());
    }

    @Test
    void privatePromptDoesNotCreatePublicAction() {
        PlayerTestAccess.clearAbilities(owner);
        ability = new AbilityInstance(ability(ActionVisibility.PRIVATE, ChoiceRequirement.OPTIONAL, net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies.SKIP));
        PlayerTestAccess.addAbility(owner, ability);
        UUID promptId = UUID.randomUUID();
        session.prompts().openBatch(List.of(prompt(promptId)));

        session.prompts().answer(owner.id(), promptId, new AbilityTarget.PlayerTarget(target.id()));
        assertFalse(session.prompts().hasPending());

        assertEquals(0, session.ledger().publicActions().size());
    }

    @Test
    void batchWaitsForEveryPrompt() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        session.prompts().openBatch(List.of(
            prompt(first),
            prompt(second)));

        session.prompts().answer(owner.id(), first, new AbilityTarget.PlayerTarget(target.id()));

        assertTrue(session.prompts().hasPending());
        assertTrue(session.prompts().hasAnswer(first));
        assertFalse(session.prompts().hasAnswer(second));
    }

    @Test
    void administrativeAbortClearsRequiredPrompt() {
        useRequiredAbility(PromptTimeoutPolicies.WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE);
        session.prompts().openBatch(List.of(prompt(UUID.randomUUID())));
        assertTrue(session.prompts().hasPending());

        int forced = session.prompts().abortPendingResolution();

        assertEquals(1, forced);
        assertFalse(session.prompts().hasPending());
    }

    @Test
    void expiredOptionalSkipPromptTimesOut() {
        UUID promptId = UUID.randomUUID();
        session.prompts().openBatch(List.of(prompt(promptId, 0)));

        session.prompts().tick(100);
        assertFalse(session.prompts().hasPending());
    }

    @Test
    void expiredRequiredPromptRemainsPendingAndCanBeAnswered() {
        useRequiredAbility(PromptTimeoutPolicies.WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE);
        UUID promptId = UUID.randomUUID();
        session.prompts().openBatch(List.of(prompt(promptId, 0)));

        session.prompts().tick(100);

        assertTrue(session.prompts().hasPending());
        assertFalse(session.prompts().hasAnswer(promptId));
        session.prompts().answer(owner.id(), promptId, new AbilityTarget.PlayerTarget(target.id()));
        assertFalse(session.prompts().hasPending());
    }

    @Test
    void requiredPlayerPromptSkipsWhenNoValidTargetExists() {
        useRequiredAbility(PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP);
        owner.markDead();
        target.markDead();
        UUID promptId = UUID.randomUUID();
        session.prompts().openBatch(List.of(new PendingAbilityPrompt(promptId, owner.id(), ability.instanceId(),
            new GameEvent.GameStarted(), TargetSpec.player(true, false), PromptVisibility.PUBLIC, 0)));

        session.prompts().tick(100);

        assertFalse(session.prompts().hasPending());
    }

    private PendingAbilityPrompt prompt(UUID id) {
        return prompt(id, 100);
    }

    private PendingAbilityPrompt prompt(UUID id, int deadline) {
        return new PendingAbilityPrompt(id, owner.id(), ability.instanceId(), new GameEvent.GameStarted(),
            TargetSpec.player(true, false), PromptVisibility.PUBLIC, deadline);
    }

    private void useRequiredAbility(net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicy timeoutPolicy) {
        PlayerTestAccess.clearAbilities(owner);
        ability = new AbilityInstance(ability(ActionVisibility.PUBLIC, ChoiceRequirement.REQUIRED, timeoutPolicy));
        PlayerTestAccess.addAbility(owner, ability);
    }

    private void useOptionalAbility(net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicy timeoutPolicy) {
        PlayerTestAccess.clearAbilities(owner);
        ability = new AbilityInstance(ability(ActionVisibility.PUBLIC, ChoiceRequirement.OPTIONAL, timeoutPolicy));
        PlayerTestAccess.addAbility(owner, ability);
    }

    private static AbilityDefinition ability(ActionVisibility visibility, ChoiceRequirement requirement,
            net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicy timeoutPolicy) {
        return new AbilityDefinition(
            "test_prompt", "ability.test_prompt", "", AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT,
            ResolutionTiming.NIGHT_END, ResolutionStep.INFORMATION, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER, OwnerLifePolicy.ALIVE_ONLY,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy.SELECTION_AND_RESOLUTION,
            1, TargetRules.OTHER_LIVING_PLAYER, (context, intent, effects) -> true, AbilityAvailability.ALWAYS,
            TargetSpec.player(true, false), null, TriggerInteraction.PROMPTED, PromptVisibility.PUBLIC, visibility,
            null, requirement, timeoutPolicy, net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.NO_EFFECT
        );
    }

    private static RoleDefinition role(String id) {
        return new RoleDefinition(id, "", "", Team.GOOD, RoleArchetype.VILLAGER, List.of(), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, List.of(), List.of());
    }

    private static GameSession session() { return TestSessionFactory.minimalPromptSession(); }
}
