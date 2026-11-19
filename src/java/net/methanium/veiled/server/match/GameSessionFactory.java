package net.methanium.veiled.server.match;

import net.methanium.veiled.game.mechanics.meeting.HandStateService;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.minecraft.server.MinecraftServer;
import net.methanium.veiled.infrastructure.voice.VoicePolicyService;

public final class GameSessionFactory {
    private final MinecraftServer server;
    private final HandStateService hands;
    private final java.util.function.Consumer<net.minecraft.server.level.ServerPlayer> enterLobby;
    private final MatchAuditStore audits;
    private final VoicePolicyService voice;
    private final ContentCatalog content;
    private final net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService rosterAnalysis;

    public GameSessionFactory(MinecraftServer server, HandStateService hands, java.util.function.Consumer<net.minecraft.server.level.ServerPlayer> enterLobby,
            MatchAuditStore audits, VoicePolicyService voice) {
        this(server, hands, enterLobby, audits, voice, ContentCatalog.fromRegistries());
    }

    public GameSessionFactory(MinecraftServer server, HandStateService hands, java.util.function.Consumer<net.minecraft.server.level.ServerPlayer> enterLobby,
            MatchAuditStore audits, VoicePolicyService voice, ContentCatalog content) {
        this(server, hands, enterLobby, audits, voice, content, new net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService(
            new net.methanium.veiled.game.content.role.roster.search.RosterPlanner(content)));
    }

    public GameSessionFactory(MinecraftServer server, HandStateService hands, java.util.function.Consumer<net.minecraft.server.level.ServerPlayer> enterLobby,
            MatchAuditStore audits, VoicePolicyService voice, ContentCatalog content,
            net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService rosterAnalysis) {
        this.server = server;
        this.hands = hands;
        this.enterLobby = java.util.Objects.requireNonNull(enterLobby);
        this.audits = audits;
        this.voice = voice;
        this.content = content;
        this.rosterAnalysis = rosterAnalysis;
    }

    public GameSession create(MatchId matchId, GameConfig config, RosterConfiguration rosterConfiguration, List<UUID> participants,
            Set<UUID> connectedParticipants, Map<UUID, String> participantNames, PreparedMatchRuntime runtime,
            RoleRoster roster, net.methanium.veiled.game.content.setup.MatchSetupPlan setupPlan, long seed) {
        net.methanium.veiled.game.content.core.roles.policies.GeneralRules.validate(config, rosterConfiguration);
        var players = new LinkedHashMap<UUID, GamePlayer>();
        for (UUID id : participants) {
            GamePlayer player = new GamePlayer(id, config.deadYesVoteLimit());
            player.setConnected(connectedParticipants.contains(id));
            players.put(id, player);
        }
        return new GameSession(matchId, new MinecraftMatchHost(server, runtime, enterLobby, participantNames, voice), config, rosterConfiguration,
            runtime.world().definition().matchMap(),
            players, roster, seed, hands, audits, content, setupPlan, rosterAnalysis);
    }
}
