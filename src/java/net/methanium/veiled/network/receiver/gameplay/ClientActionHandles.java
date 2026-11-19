package net.methanium.veiled.network.receiver.gameplay;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.*;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.error.GameRuleException;

/** Network identifiers are random and never encode actual role identity. */
public final class ClientActionHandles {
    private static final Map<GameSession, ClientActionHandles> MATCHES = new WeakHashMap<>();
    private record Slot(UUID viewer, String appearance, String action) {}
    private record Binding(UUID viewer, UUID internal, int generation) {}
    private final UUID matchId;
    private final Map<Slot, UUID> slots = new HashMap<>();
    private final Map<UUID, Binding> bindings = new HashMap<>();
    private final Map<UUID, UUID> promptHandles = new HashMap<>();
    private final Map<UUID, UUID> prompts = new HashMap<>();
    public static ClientActionHandles forSession(GameSession session) {
        return MATCHES.computeIfAbsent(session, ignored -> new ClientActionHandles(session.matchId().value()));
    }
    private ClientActionHandles(UUID matchId) { this.matchId = matchId; }

    public void refresh(GameSession session, UUID viewer) {
        var player = session.player(viewer);
        var active = new HashSet<UUID>();
        for (var ability : player.abilities()) active.add(bind(viewer, player.role().apparentDefinition().id(),
            ability.definition().id(), ability.instanceId(), player.roleGeneration()));
        for (var decision : session.collectiveNightActions().viewsFor(viewer)) active.add(bind(viewer,
            player.role().apparentDefinition().id(), "hydra_consensus", decision.instanceId(), player.roleGeneration()));
        bindings.entrySet().removeIf(entry -> entry.getValue().viewer().equals(viewer) && !active.contains(entry.getKey()));
        slots.entrySet().removeIf(entry -> entry.getKey().viewer().equals(viewer) && !active.contains(entry.getValue()));
        var pending = session.prompts().pending().stream().map(value -> value.promptId()).collect(java.util.stream.Collectors.toSet());
        session.choices().pending().forEach(value -> pending.add(value.id()));
        promptHandles.keySet().retainAll(pending);
        prompts.values().retainAll(pending);
    }

    public UUID bind(UUID viewer, String appearance, String action, UUID internal, int generation) {
        var handle = slots.computeIfAbsent(new Slot(viewer, appearance, action), ignored -> UUID.randomUUID());
        bindings.put(handle, new Binding(viewer, internal, generation));
        return handle;
    }

    public UUID require(GameSession session, UUID viewer, int round, UUID handle) {
        if (!matchId.equals(session.matchId().value())) throw new GameRuleException("STALE_MATCH");
        if (round != session.round()) throw new GameRuleException("STALE_ACTION_WINDOW");
        refresh(session, viewer);
        var binding = bindings.get(handle);
        if (binding == null || !binding.viewer().equals(viewer) || binding.generation() != session.player(viewer).roleGeneration())
            throw new GameRuleException("ABILITY_NOT_OWNED");
        return binding.internal();
    }

    public UUID prompt(UUID internal) {
        var handle = promptHandles.computeIfAbsent(internal, ignored -> UUID.randomUUID());
        prompts.put(handle, internal);
        return handle;
    }

    public UUID requirePrompt(GameSession session, UUID viewer, UUID handle) {
        if (!matchId.equals(session.matchId().value())) throw new GameRuleException("STALE_MATCH");
        var internal = prompts.get(handle);
        if (internal != null && session.choices().pending().stream().anyMatch(value ->
                value.id().equals(internal) && value.owner().equals(viewer))) return internal;
        if (internal == null || session.prompts().pending().stream().noneMatch(value ->
                value.promptId().equals(internal) && value.player().equals(viewer))) throw new GameRuleException("PROMPT_NOT_OWNED");
        return internal;
    }
}
