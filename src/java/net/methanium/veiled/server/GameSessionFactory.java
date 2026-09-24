package net.methanium.veiled.server;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.world.WorldHost;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.minecraft.server.MinecraftServer;

public final class GameSessionFactory {
    private final MinecraftServer server;
    private final HandStateService hands;
    private final WorldHost worlds;
    private final MatchAuditStore audits;
    private final ContentCatalog content;

    public GameSessionFactory(MinecraftServer server, HandStateService hands, WorldHost worlds, MatchAuditStore audits) {
        this(server, hands, worlds, audits, ContentCatalog.fromRegistries());
    }

    public GameSessionFactory(MinecraftServer server, HandStateService hands, WorldHost worlds,
            MatchAuditStore audits, ContentCatalog content) {
        this.server = server;
        this.hands = hands;
        this.worlds = worlds;
        this.audits = audits;
        this.content = content;
    }

    public GameSession create(MatchId matchId, WaitingConfig waiting, ArchetypePreset preset, List<UUID> participants,
            RuntimeMap runtimeMap, RoleRoster roster, long seed, java.util.Set<String> rolePool) {
        var players = new LinkedHashMap<UUID, GamePlayer>();
        for (UUID id : participants) players.put(id, new GamePlayer(id, waiting.gameConfig().deadYesVoteLimit()));
        return new GameSession(matchId, new MinecraftMatchHost(server, runtimeMap, worlds.lobby()), waiting.gameConfig(), preset,
            runtimeMap.definition(),
            players, roster, seed, hands, audits, content, rolePool);
    }
}
