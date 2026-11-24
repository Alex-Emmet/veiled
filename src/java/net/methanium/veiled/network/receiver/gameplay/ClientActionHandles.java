package net.methanium.veiled.network.receiver.gameplay;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.error.GameRuleException;

/** Network identifiers are random and never encode actual role identity. */
public final class ClientActionHandles {
    private static final Map<GameSession, ClientActionHandles> MATCHES = new WeakHashMap<>();
    private record Slot(int round, String appearance, String action, int generation, Object issuance) {}
    private record Binding(UUID internal, int generation, int round, Object issuance, boolean apparent) {}

    private static final class ViewerHandles {
        final Map<Slot, UUID> slots = new HashMap<>();
        final Map<UUID, Binding> bindings = new HashMap<>();
        final Map<UUID, UUID> promptHandles = new HashMap<>();
        final Map<UUID, UUID> prompts = new HashMap<>();
    }

    private final UUID matchId;
    private final Map<UUID, ViewerHandles> viewers = new HashMap<>();

    public static ClientActionHandles forSession(GameSession session) {
        return MATCHES.computeIfAbsent(session, ignored -> new ClientActionHandles(session.matchId().value()));
    }
    private ClientActionHandles(UUID matchId) { this.matchId = matchId; }

    public void refresh(GameSession session, UUID viewer) {
        var player = session.player(viewer);
        var handles = viewers.computeIfAbsent(viewer, ignored -> new ViewerHandles());
        var active = new HashSet<UUID>();
        for (var ability : player.abilities()) active.add(bindAbility(session, viewer, ability));
        for (var decision : session.collectiveNightActions().viewsFor(viewer)) active.add(bindCollective(session, viewer, decision.instanceId()));
        handles.bindings.keySet().retainAll(active);
        handles.slots.values().retainAll(active);
        handles.promptHandles.entrySet().removeIf(entry -> {
            var id = entry.getKey();
            if (session.prompts().pending(id) != null || session.choices().pending(id) != null) return false;
            handles.prompts.remove(entry.getValue());
            return true;
        });
    }

    public UUID bindAbility(GameSession session, UUID viewer, AbilityInstance ability) {
        var player = session.player(viewer);
        boolean apparent = ability.nature() == AbilityNature.APPARENT;
        return bind(viewer, session.round(), player.role().apparentDefinition().id(), ability.definition().id(),
            ability.instanceId(), player.roleGeneration(), apparent ? null : ability, apparent);
    }

    public UUID bindCollective(GameSession session, UUID viewer, UUID internal) {
        var player = session.player(viewer);
        return bind(viewer, session.round(), player.role().apparentDefinition().id(), "hydra_consensus",
            internal, player.roleGeneration(), internal, false);
    }

    private UUID bind(UUID viewer, int round, String appearance, String action, UUID internal, int generation,
            Object issuance, boolean apparent) {
        var handles = viewers.computeIfAbsent(viewer, ignored -> new ViewerHandles());
        var slot = new Slot(round, appearance, action, apparent ? 0 : generation, issuance);
        UUID handle = handles.slots.get(slot);
        if (handle == null && apparent) {
            var previous = handles.slots.entrySet().stream().filter(entry -> entry.getKey().round() == round && entry.getKey().appearance().equals(appearance)
                && entry.getKey().action().equals(action)).toList();
            if (previous.size() == 1) {
                handle = previous.getFirst().getValue();
                handles.slots.remove(previous.getFirst().getKey());
            }
        }
        if (handle == null) handle = UUID.randomUUID();
        handles.slots.put(slot, handle);
        var binding = new Binding(internal, generation, round, issuance, apparent);
        if (apparent) handles.bindings.put(handle, binding);
        else handles.bindings.putIfAbsent(handle, binding);
        return handle;
    }

    public UUID require(GameSession session, UUID viewer, int round, UUID handle) {
        if (!matchId.equals(session.matchId().value())) throw new GameRuleException("STALE_MATCH");
        if (round != session.round()) throw new GameRuleException("STALE_ACTION_WINDOW");
        var handles = viewers.get(viewer);
        var binding = handles == null ? null : handles.bindings.get(handle);
        if (binding == null || binding.round() != round
                || binding.generation() != session.player(viewer).roleGeneration()) throw new GameRuleException("ABILITY_NOT_OWNED");
        boolean owned = session.player(viewer).abilities().stream().anyMatch(ability ->
            ability.instanceId().equals(binding.internal()) && (binding.apparent()
                ? ability.nature() == AbilityNature.APPARENT
                : ability == binding.issuance()));
        if (!owned && binding.issuance() instanceof UUID) owned = session.collectiveNightActions().viewsFor(viewer).stream()
            .anyMatch(decision -> decision.instanceId().equals(binding.internal()));
        if (!owned) throw new GameRuleException("ABILITY_NOT_OWNED");
        return binding.internal();
    }

    public UUID prompt(UUID viewer, UUID internal) {
        var handles = viewers.computeIfAbsent(viewer, ignored -> new ViewerHandles());
        var handle = handles.promptHandles.computeIfAbsent(internal, ignored -> UUID.randomUUID());
        handles.prompts.put(handle, internal);
        return handle;
    }

    public UUID requirePrompt(GameSession session, UUID viewer, UUID handle) {
        if (!matchId.equals(session.matchId().value())) throw new GameRuleException("STALE_MATCH");
        var handles = viewers.get(viewer);
        var internal = handles == null ? null : handles.prompts.get(handle);
        if (internal == null) throw new GameRuleException("PROMPT_NOT_OWNED");
        var choice = session.choices().pending(internal);
        var prompt = session.prompts().pending(internal);
        if (choice != null && choice.owner().equals(viewer) || prompt != null && prompt.player().equals(viewer)) return internal;
        throw new GameRuleException("PROMPT_NOT_OWNED");
    }
}
