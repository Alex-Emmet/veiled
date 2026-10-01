package net.methanium.veiled.game;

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

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.PendingActionDeathPolicy;
import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.ResolutionTiming;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.TriggerInteraction;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.prompt.PromptService;
import net.methanium.veiled.game.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.server.GameRuleException;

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
        owner.setRole(new RoleInstance(role("owner")));
        target.setRole(new RoleInstance(role("target")));
        ability = new AbilityInstance(ability(ActionVisibility.PUBLIC));
        owner.abilities().add(ability);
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
        owner.abilities().clear();
        ability = new AbilityInstance(ability(ActionVisibility.PRIVATE));
        owner.abilities().add(ability);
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
        session.prompts().openBatch(List.of(new PendingAbilityPrompt(promptId, owner.id(), ability.instanceId(),
            new GameEvent.GameStarted(), TargetSpec.player(true, false), PromptVisibility.PUBLIC,
            0)));

        session.prompts().tick(100);
        assertFalse(session.prompts().hasPending());
    }

    @Test
    void expiredRequiredPromptRemainsPendingAndCanBeAnswered() {
        useRequiredAbility(PromptTimeoutPolicies.WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE);
        UUID promptId = UUID.randomUUID();
        session.prompts().openBatch(List.of(new PendingAbilityPrompt(promptId, owner.id(), ability.instanceId(),
            new GameEvent.GameStarted(), TargetSpec.player(true, false), PromptVisibility.PUBLIC,
            0)));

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
        return new PendingAbilityPrompt(id, owner.id(), ability.instanceId(), new GameEvent.GameStarted(),
            TargetSpec.player(true, false), PromptVisibility.PUBLIC, 100);
    }

    private void useRequiredAbility(net.methanium.veiled.game.prompt.PromptTimeoutPolicy timeoutPolicy) {
        owner.abilities().clear();
        ability = new AbilityInstance(ability(ActionVisibility.PUBLIC, ChoiceRequirement.REQUIRED, timeoutPolicy));
        owner.abilities().add(ability);
    }

    private void useOptionalAbility(net.methanium.veiled.game.prompt.PromptTimeoutPolicy timeoutPolicy) {
        owner.abilities().clear();
        ability = new AbilityInstance(ability(ActionVisibility.PUBLIC, ChoiceRequirement.OPTIONAL, timeoutPolicy));
        owner.abilities().add(ability);
    }

    private static AbilityDefinition ability(ActionVisibility visibility) {
        return new AbilityDefinition(
            "test_prompt", "ability.test_prompt", "", AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT,
            ResolutionTiming.NIGHT_END, ResolutionStep.INFORMATION, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER, OwnerLifePolicy.ALIVE_ONLY,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_AND_RESOLUTION,
            1, TargetRules.OTHER_LIVING_PLAYER, (context, intent, effects) -> true, AbilityAvailability.ALWAYS,
            TargetSpec.player(true, false), TriggerInteraction.PROMPTED, PromptVisibility.PUBLIC, visibility
        );
    }

    private static AbilityDefinition ability(ActionVisibility visibility, ChoiceRequirement requirement,
            net.methanium.veiled.game.prompt.PromptTimeoutPolicy timeoutPolicy) {
        return new AbilityDefinition(
            "test_prompt", "ability.test_prompt", "", AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT,
            ResolutionTiming.NIGHT_END, ResolutionStep.INFORMATION, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER, OwnerLifePolicy.ALIVE_ONLY,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_AND_RESOLUTION,
            1, TargetRules.OTHER_LIVING_PLAYER, (context, intent, effects) -> true, AbilityAvailability.ALWAYS,
            TargetSpec.player(true, false), null, TriggerInteraction.PROMPTED, PromptVisibility.PUBLIC, visibility,
            null, requirement, timeoutPolicy, net.methanium.veiled.game.ability.DysfunctionPolicy.NO_EFFECT
        );
    }

    private static RoleDefinition role(String id) {
        return new RoleDefinition(id, "", "", Team.GOOD, RoleArchetype.VILLAGER, List.of(), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, List.of(), List.of());
    }

    private static GameSession session() {
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID());
        var rosterConfiguration = new net.methanium.veiled.game.role.RosterConfiguration(
            new RosterCounts(2, 0, 0, 0), TestSessionFactory.allRoleIds());
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1);
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(2, 0, 0, 0));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "test", "minecraft:overworld", null, null,
            List.of(), List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), net.methanium.veiled.config.GameConfigs.standard(), 0);
        return TestSessionFactory.create(MatchId.create(), config, rosterConfiguration, ids, map, roster);
    }
}
