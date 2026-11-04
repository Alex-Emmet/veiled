package net.methanium.veiled.server.match;

import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPresentation;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.presentation.PublicLifeState;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.network.payload.match.SplashPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.methanium.veiled.Veiled;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.methanium.veiled.voice.VoicePolicyService;
import net.methanium.veiled.network.notice.UiNoticePriority;
import net.methanium.veiled.config.VeiledTicks;

public final class MinecraftPresentation implements MatchPresentation {
    private static final String MATCH_TEAM_NAME = "veiled_game";
    // C2 is baked into this sample, 18 semitones below F#3, to avoid Minecraft's 0.5 pitch floor.
    private static final Holder<SoundEvent> VOTE_NO = Holder.direct(
        SoundEvent.createVariableRangeEvent(Veiled.id("vote_no")));
    // The vanilla snare's reference pitch is F#3. C#4 is seven semitones higher.
    private static final float VOTE_YES_PITCH = (float) Math.pow(2.0, 7.0 / 12.0);

    private final GameSession session;
    private final MinecraftServer server;
    private final MinecraftMatchHost minecraft;
    private final VoicePolicyService voice;
    private final PublicLifeState publicLife = new PublicLifeState();
    private long nextEventId;

    public MinecraftPresentation(GameSession session, MinecraftServer server, MinecraftMatchHost minecraft,
            VoicePolicyService voice) {
        this.session = session;
        this.server = server;
        this.minecraft = minecraft;
        this.voice = voice;
    }

    public void beginMatch() {
        publicLife.clear();
        nextEventId = 0;
        clearStaleMatchTeam(server);

        PlayerTeam team = server.getScoreboard().addPlayerTeam(MATCH_TEAM_NAME);
        configureMatchTeam(team);

        for (GamePlayer gamePlayer : session.players()) {
            restoreParticipant(gamePlayer.id());
        }
    }

    public void restoreParticipant(UUID playerId) {
        GamePlayer gamePlayer = session.findPlayer(playerId);
        if (gamePlayer == null) return;
        ServerPlayer player = minecraft.player(playerId);
        if (player == null) return;

        PlayerTeam team = requireMatchTeam();
        server.getScoreboard().addPlayerToTeam(player.getScoreboardName(), team);
        player.setInvisible(!publicLife.alive(gamePlayer.id()));
    }

    public void revealLifeState(UUID playerId) {
        GamePlayer player = session.player(playerId);
        publicLife.reveal(playerId, player.alive());
        restoreParticipant(playerId);
    }

    public void revealAllLifeStates() {
        publicLife.clear();
        for (GamePlayer player : session.players()) {
            publicLife.reveal(player.id(), player.alive());
        }
        for (GamePlayer gamePlayer : session.players()) {
            restoreParticipant(gamePlayer.id());
        }
    }

    public boolean publiclyAlive(UUID playerId) {
        return publicLife.alive(playerId);
    }

    public void endMatch() {
        voice.clearDefendingSpeaker();
        for (GamePlayer gamePlayer : session.players()) {
            ServerPlayer player = minecraft.player(gamePlayer.id());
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
        ServerPlayer player = minecraft.player(id);
        if (player != null) player.setGlowingTag(glowing);
    }

    @Override
    public void setDefendingSpeaker(UUID playerId, double gain) {
        voice.setDefendingSpeaker(playerId, gain);
    }

    @Override
    public void clearDefendingSpeaker() {
        voice.clearDefendingSpeaker();
    }

    @Override
    public void playVoteSound(UUID playerId, VoteIntent intent) {
        ServerPlayer voter = minecraft.player(playerId);
        if (voter == null) return;
        var origin = voter.position();
        var sound = intent == VoteIntent.YES ? SoundEvents.NOTE_BLOCK_SNARE : VOTE_NO;
        float pitch = intent == VoteIntent.YES ? VOTE_YES_PITCH : 1.0F;
        long seed = voter.getRandom().nextLong();
        for (ServerPlayer listener : voter.level().players()) {
            // Extend attenuation to reach every listener without moving the sound's origin.
            float volume = Math.max(1.0F, (float) (listener.position().distanceTo(origin) / 16.0 + 1.0));
            listener.connection.send(new ClientboundSoundPacket(sound, SoundSource.BLOCKS,
                origin.x, origin.y, origin.z, volume, pitch, seed));
        }
    }

    public void splash(UUID id, String title, String subtitle) {
        splash(id, title, subtitle, "");
    }

    public void splash(UUID id, String title, String subtitle, String argument) {
        splash(id, title, subtitle, argument, net.methanium.veiled.network.notice.UiNoticePriority.INFORMATION, "information");
    }

    @Override
    public void splash(UUID id, String title, String subtitle, String argument,
            net.methanium.veiled.network.notice.UiNoticePriority priority, String group) {
        sendSplash(id, new SplashPayload(title, subtitle, argument, duration(priority), priority, group,
            Long.toString(++nextEventId), session.matchId().value(), session.phase()));
    }

    private void sendSplash(UUID id, SplashPayload payload) {
        ServerPlayer player = minecraft.player(id);
        if (player != null) ServerPlayNetworking.send(player, payload);
    }

    private long duration(UiNoticePriority priority) {
        return switch (priority) {
            case ROLE_ASSIGNMENT -> VeiledTicks.seconds(6);
            case PUBLIC_DECLARATION -> VeiledTicks.seconds(8);
            case LIFE_EVENT -> VeiledTicks.seconds(5);
            case NOMINATION -> VeiledTicks.seconds(4);
            default -> session.config().eventSplashTicks();
        };
    }

    public void splashAll(String title, String subtitle) {
        splashAll(title, subtitle, "");
    }

    public void splashAll(String title, String subtitle, String argument) {
        splashAll(title, subtitle, argument, UiNoticePriority.INFORMATION, "information");
    }

    @Override
    public void splashAll(String title, String subtitle, String argument,
            net.methanium.veiled.network.notice.UiNoticePriority priority, String group) {
        var payload = new SplashPayload(title, subtitle, argument, duration(priority), priority, group,
            Long.toString(++nextEventId), session.matchId().value(), session.phase());
        for (GamePlayer player : session.players()) sendSplash(player.id(), payload);
        var manager = net.methanium.veiled.server.ServerRuntime.find(server);
        if (manager != null) for (var entry : manager.observers().entries()) {
            if (entry.matchId().equals(session.matchId())) sendSplash(entry.playerId(), payload);
        }
    }
}
