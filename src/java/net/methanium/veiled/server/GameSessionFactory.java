package net.methanium.veiled.server;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.WorldManager;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.minecraft.server.MinecraftServer;

public final class GameSessionFactory {
    private final MinecraftServer server;
    private final HandStateService hands;
    private final WorldManager worlds;
    private final MatchAuditStore audits;
    private final ContentCatalog content;

    public GameSessionFactory(MinecraftServer server, HandStateService hands, WorldManager worlds, MatchAuditStore audits) {
        this(server, hands, worlds, audits, ContentCatalog.fromRegistries());
    }

    public GameSessionFactory(MinecraftServer server, HandStateService hands, WorldManager worlds,
            MatchAuditStore audits, ContentCatalog content) {
        this.server = server;
        this.hands = hands;
        this.worlds = worlds;
        this.audits = audits;
        this.content = content;
    }

    public GameSession create(WaitingConfig waiting, ArchetypePreset preset, List<UUID> participants,
            MapDefinition map, RoleRoster roster, long seed) {
        var players = new LinkedHashMap<UUID, GamePlayer>();
        for (UUID id : participants) players.put(id, new GamePlayer(id, waiting.gameConfig().deadYesVoteLimit()));
        return new GameSession(new MinecraftMatchHost(server, map, worlds), waiting.gameConfig(), preset, map,
            players, roster, seed, hands, audits, content);
    }
}
