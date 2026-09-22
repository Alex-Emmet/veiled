package net.methanium.veiled.game.presentation;

import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.network.payload.SplashPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

public final class GamePresentation {
    private static final String MATCH_TEAM_NAME = "veiled_game";

    private final GameSession session;
    private final MinecraftServer server;
    private final PublicLifeState publicLife = new PublicLifeState();

    public GamePresentation(GameSession session, MinecraftServer server) {
        this.session = session;
        this.server = server;
    }

    public void beginMatch() {
        publicLife.clear();
        clearStaleMatchTeam(server);

        PlayerTeam team = server.getScoreboard().addPlayerTeam(MATCH_TEAM_NAME);
        configureMatchTeam(team);

        for (GamePlayer gamePlayer : session.players()) {
            ServerPlayer player = session.serverPlayer(gamePlayer.id());
            if (player != null) restoreParticipant(player);
        }
    }

    public void restoreParticipant(ServerPlayer player) {
        GamePlayer gamePlayer = session.findPlayer(player.getUUID());
        if (gamePlayer == null) return;

        PlayerTeam team = requireMatchTeam();
        server.getScoreboard().addPlayerToTeam(player.getScoreboardName(), team);
        player.setInvisible(!publicLife.alive(gamePlayer.id()));
    }

    public void revealLifeState(UUID playerId) {
        GamePlayer player = session.player(playerId);
        publicLife.reveal(playerId, player.alive());
        ServerPlayer serverPlayer = session.serverPlayer(playerId);
        if (serverPlayer != null) restoreParticipant(serverPlayer);
    }

    public void revealAllLifeStates() {
        publicLife.clear();
        for (GamePlayer player : session.players()) {
            publicLife.reveal(player.id(), player.alive());
        }
        for (GamePlayer gamePlayer : session.players()) {
            ServerPlayer player = session.serverPlayer(gamePlayer.id());
            if (player != null) restoreParticipant(player);
        }
    }

    public boolean publiclyAlive(UUID playerId) {
        return publicLife.alive(playerId);
    }

    public void endMatch() {
        for (GamePlayer gamePlayer : session.players()) {
            ServerPlayer player = session.serverPlayer(gamePlayer.id());
            if (player != null) player.setInvisible(false);
        }

        PlayerTeam team = server.getScoreboard().getPlayerTeam(MATCH_TEAM_NAME);
        if (team != null) server.getScoreboard().removePlayerTeam(team);
        publicLife.clear();
    }

    public static void clearStaleMatchTeam(MinecraftServer server) {
        Scoreboard scoreboard = server.getScoreboard();
        PlayerTeam team = scoreboard.getPlayerTeam(MATCH_TEAM_NAME);
        if (team != null) scoreboard.removePlayerTeam(team);
    }

    private PlayerTeam requireMatchTeam() {
        PlayerTeam team = server.getScoreboard().getPlayerTeam(MATCH_TEAM_NAME);
        if (team == null) {
            team = server.getScoreboard().addPlayerTeam(MATCH_TEAM_NAME);
            configureMatchTeam(team);
        }
        return team;
    }

    private void configureMatchTeam(PlayerTeam team) {
        team.setSeeFriendlyInvisibles(true);
        team.setAllowFriendlyFire(true);
    }

    public void setNomineeGlow(UUID id, boolean glowing) {
        ServerPlayer player = session.serverPlayer(id);
        if (player != null) player.setGlowingTag(glowing);
    }

    public void splash(UUID id, String title, String subtitle) {
        splash(id, title, subtitle, "");
    }

    public void splash(UUID id, String title, String subtitle, String argument) {
        ServerPlayer player = session.serverPlayer(id);
        if (player != null) ServerPlayNetworking.send(player, new SplashPayload(title, subtitle, argument,
            Math.toIntExact(session.config().eventSplashTicks())));
    }

    public void splashAll(String title, String subtitle) {
        splashAll(title, subtitle, "");
    }

    public void splashAll(String title, String subtitle, String argument) {
        for (GamePlayer player : session.players()) splash(player.id(), title, subtitle, argument);
    }
}
