package net.methanium.veiled.game.prompt;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.fixtures.FakeMatchHost;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.match.*;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.mechanics.prompt.PromptAnswer;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutContext;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicy;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;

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
        net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.initialize();
        net.methanium.veiled.game.content.role.definition.RoleRegistry.initialize();
        List<UUID> ids = java.util.stream.IntStream.range(0, 5).mapToObj(ignored -> UUID.randomUUID()).toList();
        var counts = new RosterCounts(3, 0, 1, 1);
        Set<String> rolePool = Set.of("washerwoman", "librarian", "investigator", "chef", "empath", "monk",
            "ravenkeeper", "butler", "drunk", "poisoner", "spy", "imp");
        var configuration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(counts, rolePool);
        var config = TestSessionFactory.fastConfig().build();
        var players = new java.util.LinkedHashMap<UUID, GamePlayer>();
        ids.forEach(id -> players.put(id, new GamePlayer(id, 1)));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "timeout-test", "Timeout test", "minecraft:overworld", null, null,
            List.of(), List.of(new net.methanium.veiled.map.model.position.PositionRegion(0, 0, 0, 0, 0, 1)),
            net.methanium.veiled.config.model.GameConfigs.standard(), 0);
        GameSession session = new GameSession(MatchId.create(), new FakeMatchHost(), config, configuration, map.matchMap(), players,
            new RoleRoster(Map.of(), List.of(), counts), 0L, new HandStateService(),
            new net.methanium.veiled.debug.InMemoryMatchAuditStore(), ContentCatalog.fromRegistries());
        GamePlayer actor = session.players().getFirst();
        GamePlayer target = session.players().get(1);
        if (!hasCandidate) {
            session.players().forEach(GamePlayer::markDead);
        }
        var definition = new RoleDefinition("timeout-test", "", "", Team.GOOD, RoleArchetype.VILLAGER,
            List.of(), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE,
            List.of(), List.of());
        PlayerTestAccess.setRole(actor, new RoleInstance(definition));
        PlayerTestAccess.setRole(target, new RoleInstance(definition));
        var abilityDefinition = PromptServiceTestAbility.create();
        AbilityInstance ability = new AbilityInstance(abilityDefinition);
        PlayerTestAccess.addAbility(actor, ability);
        TargetSpec spec = TargetSpec.player(true, false);
        var prompt = new PendingAbilityPrompt(UUID.randomUUID(), actor.id(), ability.instanceId(),
            new GameEvent.GameStarted(), spec, net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility.PRIVATE, 0);
        return new PromptTimeoutContext(session, prompt, actor, ability);
    }

    private static final class PromptServiceTestAbility {
        private static net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition create() {
            return net.methanium.veiled.game.fixtures.TestAbilityDefinition.create("timeout-test", "", "",
                net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger.ACTIVE_NIGHT,
                net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NIGHT,
                net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming.NIGHT_END,
                net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep.INFORMATION,
                net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_ONLY,
                net.methanium.veiled.game.mechanics.ability.target.TargetRules.OTHER_LIVING_PLAYER,
                TargetSpec.player(true, false), net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction.PROMPTED);
        }
    }
}
