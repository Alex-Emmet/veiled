package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.prompt.PromptAnswer;
import net.methanium.veiled.game.prompt.PromptTimeoutContext;
import net.methanium.veiled.game.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.prompt.PromptTimeoutPolicy;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.server.HandStateService;

class PromptTimeoutPoliciesTest {
    @Test
    void randomValidPlayerOrSkipSelectsCandidateWhenAvailable() {
        var context = context(true);
        assertInstanceOf(PromptAnswer.Target.class,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP.resolve(context).orElseThrow());
    }

    @Test
    void randomValidPlayerOrSkipSkipsWithoutCandidate() {
        var context = context(false);
        assertInstanceOf(PromptAnswer.Skipped.class,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_SKIP.resolve(context).orElseThrow());
    }

    @Test
    void randomValidPlayerOrWaitSelectsCandidateWhenAvailable() {
        var context = context(true);
        assertInstanceOf(PromptAnswer.Target.class,
            PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_WAIT.resolve(context).orElseThrow());
    }

    @Test
    void randomValidPlayerOrWaitWaitsWithoutCandidate() {
        assertTrue(PromptTimeoutPolicies.RANDOM_VALID_PLAYER_OR_WAIT.resolve(context(false)).isEmpty());
    }

    @Test
    void requiredPlayerPolicyWaitsWhileCandidateExists() {
        assertTrue(PromptTimeoutPolicies.WAIT_FOR_VALID_PLAYER_OR_SKIP_IF_NONE.resolve(context(true)).isEmpty());
    }

    @Test
    void requiredPlayerPolicySkipsOnlyWhenNoCandidateExists() {
        assertInstanceOf(PromptAnswer.Skipped.class,
            PromptTimeoutPolicies.WAIT_FOR_VALID_PLAYER_OR_SKIP_IF_NONE.resolve(context(false)).orElseThrow());
    }

    private static PromptTimeoutContext context(boolean hasCandidate) {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        net.methanium.veiled.game.role.RoleRegistry.initialize();
        List<UUID> ids = java.util.stream.IntStream.range(0, 5).mapToObj(ignored -> UUID.randomUUID()).toList();
        var counts = new RosterCounts(3, 0, 1, 1);
        Set<String> rolePool = Set.of("washerwoman", "librarian", "investigator", "chef", "empath", "monk",
            "ravenkeeper", "butler", "drunk", "poisoner", "spy", "imp");
        var preset = new ArchetypePreset("timeout-test", Map.of(5, counts), rolePool);
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1);
        var players = new java.util.LinkedHashMap<UUID, GamePlayer>();
        ids.forEach(id -> players.put(id, new GamePlayer(id, 1)));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "timeout-test", "Timeout test", "minecraft:overworld", null, null,
            List.of(), List.of(new net.methanium.veiled.map.PositionRegion(0, 0, 0, 0, 0, 1)),
            net.methanium.veiled.config.GameConfigs.standard(), 0);
        GameSession session = new GameSession(MatchId.create(), new FakeMatchHost(), config, preset, map, players,
            new RoleRoster(Map.of(), List.of(), counts), 0L, new HandStateService(),
            net.methanium.veiled.debug.MatchAuditStore.defaultStore(), ContentCatalog.fromRegistries(),
            rolePool);
        GamePlayer actor = session.players().getFirst();
        GamePlayer target = session.players().get(1);
        if (!hasCandidate) {
            session.players().forEach(GamePlayer::markDead);
        }
        var definition = new RoleDefinition("timeout-test", "", "", Team.GOOD, RoleArchetype.VILLAGER,
            List.of(), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE,
            List.of(), List.of());
        actor.setRole(new RoleInstance(definition));
        target.setRole(new RoleInstance(definition));
        var abilityDefinition = PromptServiceTestAbility.create();
        AbilityInstance ability = new AbilityInstance(abilityDefinition);
        actor.abilities().add(ability);
        TargetSpec spec = TargetSpec.player(true, false);
        var prompt = new PendingAbilityPrompt(UUID.randomUUID(), actor.id(), ability.instanceId(),
            new GameEvent.GameStarted(), spec, net.methanium.veiled.game.ability.PromptVisibility.PRIVATE, 0);
        return new PromptTimeoutContext(session, prompt, actor, ability);
    }

    private static final class PromptServiceTestAbility {
        private static net.methanium.veiled.game.ability.AbilityDefinition create() {
            return new net.methanium.veiled.game.ability.AbilityDefinition("timeout-test", "", "",
                net.methanium.veiled.game.ability.AbilityTrigger.ACTIVE_NIGHT,
                net.methanium.veiled.game.ability.ActionWindow.NIGHT,
                net.methanium.veiled.game.ability.ResolutionTiming.NIGHT_END,
                net.methanium.veiled.game.ability.ResolutionStep.INFORMATION,
                net.methanium.veiled.game.ability.DeliveryTiming.IMMEDIATE,
                net.methanium.veiled.game.ability.ConsumptionTiming.ON_SUCCESS,
                net.methanium.veiled.game.ability.UseResetPolicy.NEVER,
                net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_ONLY,
                net.methanium.veiled.game.ability.PendingActionDeathPolicy.RESOLVE_AFTER_DEATH,
                net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_AND_RESOLUTION,
                1, net.methanium.veiled.game.ability.TargetRules.OTHER_LIVING_PLAYER,
                (context, intent, effects) -> true,
                net.methanium.veiled.game.ability.AbilityAvailability.ALWAYS,
                TargetSpec.player(true, false), net.methanium.veiled.game.ability.TriggerInteraction.PROMPTED,
                net.methanium.veiled.game.ability.PromptVisibility.PRIVATE,
                net.methanium.veiled.game.ability.ActionVisibility.PRIVATE);
        }
    }
}
