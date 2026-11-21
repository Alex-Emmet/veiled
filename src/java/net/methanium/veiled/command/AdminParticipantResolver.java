package net.methanium.veiled.command;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.runtime.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.error.GameRuleException;

public final class AdminParticipantResolver {
    private AdminParticipantResolver() {}

    public static UUID resolveKnown(net.minecraft.commands.CommandSourceStack source, String raw) {
        var manager = net.methanium.veiled.server.ServerRuntime.get(source.getServer());
        var known = new java.util.LinkedHashMap<UUID, String>();
        manager.connections().waitingRosterEntries().forEach(entry -> known.put(entry.playerId(), entry.lastKnownName()));
        manager.connections().knownPlayerEntries().forEach(entry -> known.put(entry.playerId(), entry.name()));
        if (manager.session() != null) manager.session().players().forEach(player ->
            known.put(player.id(), manager.session().playerName(player.id())));
        source.getServer().getPlayerList().getPlayers().forEach(player -> known.put(player.getUUID(), player.getGameProfile().name()));
        UUID parsed = null;
        try { parsed = UUID.fromString(raw); }
        catch (IllegalArgumentException notUuid) { }
        if (parsed != null) {
            if (!known.containsKey(parsed)) throw new GameRuleException("UNKNOWN_MATCH_PARTICIPANT", List.of(raw));
            return parsed;
        }
        var matches = known.entrySet().stream().filter(entry -> entry.getValue().equalsIgnoreCase(raw)).toList();
        if (matches.isEmpty()) throw new GameRuleException("UNKNOWN_MATCH_PARTICIPANT", List.of(raw));
        if (matches.size() != 1) throw new GameRuleException("AMBIGUOUS_MATCH_PARTICIPANT", List.of(raw));
        return matches.getFirst().getKey();
    }

    public static UUID resolve(GameSession session, String raw) {
        UUID parsed = null;
        try { parsed = UUID.fromString(raw); }
        catch (IllegalArgumentException notUuid) { }
        if (parsed != null) {
            session.requireParticipant(parsed);
            return parsed;
        }
        var matches = session.players().stream()
            .filter(player -> session.playerName(player.id()).equalsIgnoreCase(raw)).toList();
        if (matches.isEmpty()) throw new GameRuleException("UNKNOWN_MATCH_PARTICIPANT", List.of(raw));
        if (matches.size() != 1) throw new GameRuleException("AMBIGUOUS_MATCH_PARTICIPANT", List.of(raw));
        return matches.getFirst().id();
    }
}
