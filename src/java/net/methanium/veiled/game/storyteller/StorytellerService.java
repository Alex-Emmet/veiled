package net.methanium.veiled.game.storyteller;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.action.KnowledgeGrant;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.RoleMemoryBooleanEffect;
import net.methanium.veiled.game.production.ProductionMemoryKeys;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.KnowledgeEntry;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.server.GameRuleException;

public final class StorytellerService {
    private final GameSession session;
    private final Map<UUID, StorytellerRequest> pending = new LinkedHashMap<>();
    private final Map<UUID, String> answers = new LinkedHashMap<>();
    private final Map<String, StorytellerResponseHandler> handlers = new LinkedHashMap<>();

    public StorytellerService(GameSession session) {
        this.session = session;
        registerHandler("artist_answer", (game, request, answer) -> {
            if (!(answer instanceof StorytellerAnswer.YesNo yesNo)) return List.of();
            AbilityInstance ability = game.findAbility(game.player(request.requestingPlayer()), request.abilityInstance());
            ResolutionAccumulator effects = new ResolutionAccumulator();
            effects.knowledge(new KnowledgeGrant(request.requestingPlayer(), new KnowledgeEntry(
                ObservationType.BOOLEAN_RESULT, null, InformationValue.yesNo(yesNo.value()), "artist_answer")));
            return List.of(new AbilityResolution(ability,
                new AbilityIntent(request.requestingPlayer(), request.abilityInstance(), new net.methanium.veiled.game.ability.AbilityTarget.NoTarget()),
                effects, true));
        });
        registerHandler("savant_answer", (game, request, answer) -> {
            if (!(answer instanceof StorytellerAnswer.Text text)) return List.of();
            AbilityInstance ability = game.findAbility(game.player(request.requestingPlayer()), request.abilityInstance());
            ResolutionAccumulator effects = new ResolutionAccumulator();
            effects.knowledge(new KnowledgeGrant(request.requestingPlayer(), new KnowledgeEntry(
                ObservationType.CUSTOM, null, InformationValue.text(text.value()), "savant_answer")));
            return List.of(new AbilityResolution(ability,
                new AbilityIntent(request.requestingPlayer(), request.abilityInstance(), new net.methanium.veiled.game.ability.AbilityTarget.NoTarget()),
                effects, true));
        });
        registerHandler("gossip_truth", (game, request, answer) -> {
            if (!(answer instanceof StorytellerAnswer.YesNo yesNo)) return List.of();
            AbilityInstance ability = game.findAbility(game.player(request.requestingPlayer()), request.abilityInstance());
            ResolutionAccumulator effects = new ResolutionAccumulator();
            effects.roleMemory(new RoleMemoryBooleanEffect(request.requestingPlayer(),
                ProductionMemoryKeys.GOSSIP_PENDING, yesNo.value()));
            return List.of(new AbilityResolution(ability,
                new AbilityIntent(request.requestingPlayer(), request.abilityInstance(), new net.methanium.veiled.game.ability.AbilityTarget.NoTarget()),
                effects, true));
        });
    }
    public Map<UUID, StorytellerRequest> pending() { return Map.copyOf(pending); }
    public Map<UUID, String> answers() { return Map.copyOf(answers); }
    public void registerHandler(String id, StorytellerResponseHandler handler) { handlers.put(id, handler); }
    public void request(StorytellerRequest request) { pending.put(request.id(), request); }

    public void answer(UUID requestId, String value) {
        StorytellerRequest request = pending.get(requestId);
        if (request == null) throw new GameRuleException("Unknown storyteller request");
        StorytellerAnswer answer = switch (request.type()) {
            case YES_NO -> new StorytellerAnswer.YesNo(Boolean.parseBoolean(value));
            case PLAYER -> new StorytellerAnswer.Player(UUID.fromString(value));
            case ROLE -> new StorytellerAnswer.Role(value);
            case TEXT -> new StorytellerAnswer.Text(value);
        };
        answer(requestId, answer);
    }

    public void answer(UUID requestId, StorytellerAnswer answer) {
        StorytellerRequest request = pending.get(requestId);
        if (request == null) throw new GameRuleException("Unknown storyteller request");
        if (!request.handlerId().isEmpty() && !handlers.containsKey(request.handlerId())) {
            throw new GameRuleException("Unknown storyteller handler: " + request.handlerId());
        }
        pending.remove(requestId);
        answers.put(requestId, answer.toString());
        if (request.handlerId().isEmpty()) return;
        StorytellerResponseHandler handler = handlers.get(request.handlerId());
        List<AbilityResolution> results = handler.handle(session, request, answer);
        session.applyAbilityResolutions(results);
    }

    public void killTinker(UUID playerId) {
        var player = session.player(playerId);
        if (!player.alive() || !"tinker".equals(player.role().definition().id())) {
            throw new GameRuleException("Player is not a living Tinker");
        }
        var deaths = session.deaths().resolve(List.of(new net.methanium.veiled.game.death.DeathRequest(
            playerId, net.methanium.veiled.game.DeathCause.ABILITY, List.of(), false)));
        session.resolution().enqueueBatch(deaths.stream().map(death ->
            (net.methanium.veiled.game.event.GameEvent) new net.methanium.veiled.game.event.GameEvent.PlayerDied(death)).toList());
        session.resolution().pump();
    }
}
