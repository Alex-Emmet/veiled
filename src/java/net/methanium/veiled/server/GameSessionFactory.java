package net.methanium.veiled.server;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchId;
import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.world.PreparedMatchRuntime;
import net.methanium.veiled.world.WorldHost;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.minecraft.server.MinecraftServer;
import net.methanium.veiled.voice.VoicePolicyService;

public final class GameSessionFactory {
    private final MinecraftServer server;
    private final HandStateService hands;
    private final WorldHost worlds;
    private final MatchAuditStore audits;
    private final VoicePolicyService voice;
    private final ContentCatalog content;
    private final net.methanium.veiled.game.role.RosterAnalysisService rosterAnalysis;

    public GameSessionFactory(MinecraftServer server, HandStateService hands, WorldHost worlds,
            MatchAuditStore audits, VoicePolicyService voice) {
        this(server, hands, worlds, audits, voice, ContentCatalog.fromRegistries());
    }

    public GameSessionFactory(MinecraftServer server, HandStateService hands, WorldHost worlds,
            MatchAuditStore audits, VoicePolicyService voice, ContentCatalog content) {
        this(server, hands, worlds, audits, voice, content, new net.methanium.veiled.game.role.RosterAnalysisService(
            new net.methanium.veiled.game.role.RosterPlanner(content)));
    }

    public GameSessionFactory(MinecraftServer server, HandStateService hands, WorldHost worlds,
            MatchAuditStore audits, VoicePolicyService voice, ContentCatalog content,
            net.methanium.veiled.game.role.RosterAnalysisService rosterAnalysis) {
        this.server = server;
        this.hands = hands;
        this.worlds = worlds;
        this.audits = audits;
        this.voice = voice;
        this.content = content;
        this.rosterAnalysis = rosterAnalysis;
    }

    public GameSession create(MatchId matchId, GameConfig config, RosterConfiguration rosterConfiguration, List<UUID> participants,
            Set<UUID> connectedParticipants, Map<UUID, String> participantNames, PreparedMatchRuntime runtime,
            RoleRoster roster, net.methanium.veiled.game.setup.MatchSetupPlan setupPlan, long seed) {
        net.methanium.veiled.game.core.GeneralRules.validate(config, rosterConfiguration);
        var players = new LinkedHashMap<UUID, GamePlayer>();
        for (UUID id : participants) {
            GamePlayer player = new GamePlayer(id, config.deadYesVoteLimit());
            player.setConnected(connectedParticipants.contains(id));
            players.put(id, player);
        }
        return new GameSession(matchId, new MinecraftMatchHost(server, runtime, worlds.waitingAnchor(), participantNames, voice), config, rosterConfiguration,
            runtime.world().definition(),
            players, roster, seed, hands, audits, content, setupPlan, rosterAnalysis);
    }
}
