package net.methanium.veiled.server.match;

import net.methanium.veiled.game.session.contract.*;
import net.methanium.veiled.game.session.state.*;

import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.game.history.output.DetachedHistoryWork;
import net.methanium.veiled.game.history.output.FinalHistorySnapshot;
import net.methanium.veiled.game.session.ending.MatchEndPreparation;
import net.methanium.veiled.game.session.ending.MatchEndPresentation;
import net.methanium.veiled.presentation.journal.storage.MatchJournal;
import net.methanium.veiled.presentation.journal.storage.PendingNarrativeProjection;
import net.methanium.veiled.presentation.recap.ending.MatchEndPlan;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.spatial.SpatialContextUpdate;
import net.methanium.veiled.presentation.recap.FinalMatchProjection;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.contract.MatchPresentation;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.knowledge.presentation.PublicLifeState;
import net.methanium.veiled.game.participant.player.GamePlayer;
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
import net.methanium.veiled.infrastructure.voice.VoicePolicyService;
import net.methanium.veiled.network.notice.UiNoticePriority;
import net.methanium.veiled.config.model.VeiledTicks;

public final class MinecraftPresentation implements MatchPresentation {
    private static final long RESULT_PREPARATION_NANOS = TimeUnit.SECONDS.toNanos(5);
    private static final String MATCH_TEAM_NAME = "veiled_game";
    private static final int NOTICE_SENDS_PER_TICK = 128;
    // C2 is baked into this sample, 18 semitones below F#3, to avoid Minecraft's 0.5 pitch floor.
    private static final Holder<SoundEvent> VOTE_NO = Holder.direct(
        SoundEvent.createVariableRangeEvent(Veiled.id("vote_no")));
    // The vanilla snare's reference pitch is F#3. C#4 is seven semitones higher.
    private static final float VOTE_YES_PITCH = (float) Math.pow(2.0, 7.0 / 12.0);

    private final GameSession session;
    private MatchEndPlan matchEndPlan;
    private FinalHistorySnapshot finalHistory;
    private net.methanium.veiled.server.recap.ServerRecapDelivery.AcceptedRecap recapAcceptance;
    private boolean historyAccepted;
    private FinalMatchProjection projection;
    private CompletableFuture<FinalMatchProjection.Compact> compactPreparation;
    private long projectionGeneration;
    private long preparationDeadline;
    private boolean livePreparationStarted;
    private final MinecraftServer server;
    private final MinecraftMatchHost minecraft;
    private final VoicePolicyService voice;
    private final PublicLifeState publicLife = new PublicLifeState();
    private record PendingNotice(UUID recipient, SpatialContextUpdate context, SplashPayload payload, long expiresAt) {}
    private final ArrayDeque<PendingNotice> notices = new ArrayDeque<>();
    private final OutputDeliveryAttempts<PendingNotice> noticeAttempts = new OutputDeliveryAttempts<>();
    private long nextEventId;

    public MinecraftPresentation(GameSession session, MinecraftServer server, MinecraftMatchHost minecraft,
            VoicePolicyService voice) {
        this.session = session;
        this.server = server;
        this.minecraft = minecraft;
        this.voice = voice;
    }

    @Override public void matchEndPreparationFailed(RuntimeException failure) {
        net.methanium.veiled.Veiled.LOGGER.error("Could not prepare live match result", failure);
    }
    @Override
    public void sealHistory(FinalHistorySnapshot history) {
        if (finalHistory != null && finalHistory != history)
            throw new IllegalStateException("Match history is already frozen");
        if (historyAccepted) return;

        var manager = ServerRuntime.find(server);
        if (finalHistory == null) {
            UUID room = manager == null ? new UUID(0, 0) : manager.roomEpoch();
            var result = history.result();
            var identity = new FinalMatchProjection.Identity(room, result.matchId(), result.throughFactId(),
                result.outcomeFactId(), ++projectionGeneration);
            projection = new FinalMatchProjection(identity, history, session.content());
            finalHistory = history;
        }
        if (manager != null) recapAcceptance = manager.recaps().captureFrozen(session, projection);
        historyAccepted = true;
    }

    @Override public boolean historySealed() { return historyAccepted; }
    public FinalMatchProjection projection() { return projection; }
    public net.methanium.veiled.server.recap.ServerRecapDelivery.AcceptedRecap recapAcceptance() { return recapAcceptance; }

    @Override
    public boolean finalHistoryAvailable() {
        return session.journal() instanceof MatchJournal journal && journal.path() != null;
    }

    @Override
    public DetachedHistoryWork prepareFinalHistory() {
        return new PendingNarrativeProjection(finalHistory, session.content(), projection,
            ((MatchJournal) session.journal()).path());
    }

    @Override
    public void startMatchEndPreparation(FinalHistorySnapshot history) {
        if (!historyAccepted || finalHistory != history)
            throw new IllegalArgumentException("Live result requires accepted frozen history");
        if (livePreparationStarted) return;

        var manager = ServerRuntime.find(server);
        compactPreparation = manager == null
            ? CompletableFuture.failedFuture(new IllegalStateException("Match output owner is unavailable"))
            : manager.recaps().prepareCompact(projection);
        preparationDeadline = System.nanoTime() + RESULT_PREPARATION_NANOS;
        livePreparationStarted = true;
    }

    @Override
    public MatchEndPreparation pollMatchEndPreparation() {
        if (!livePreparationStarted) throw new IllegalStateException("Live result preparation has not started");
        var compact = projection.compact();
        if (compact == null && System.nanoTime() - preparationDeadline < 0
                && !compactPreparation.isCompletedExceptionally()) return new MatchEndPreparation.Pending();
        try {
            if (compact == null) {
                if (compactPreparation.isCompletedExceptionally()) compactPreparation.join();
                throw new IllegalStateException("Live result preparation timed out");
            }
            var manager = ServerRuntime.find(server);
            if (manager == null || !projection.identity().room().equals(manager.roomEpoch()))
                throw new IllegalStateException("Live result does not belong to the current room and match");
            matchEndPlan = compact.plan();
            if (compact.failure() != null)
                return new MatchEndPreparation.Failed(compact.failure(), receipt(matchEndPlan));
            return new MatchEndPreparation.Ready(receipt(matchEndPlan));
        } catch (RuntimeException failure) {
            var cause = failure instanceof CompletionException && failure.getCause() instanceof RuntimeException underlying
                ? underlying : failure;
            matchEndPlan = MatchEndPlan.fallback(finalHistory.result());
            return new MatchEndPreparation.Failed(cause, receipt(matchEndPlan));
        }
    }

    private static MatchEndPresentation receipt(MatchEndPlan plan) {
        return new MatchEndPresentation(plan.contentHash(), plan.recap().story().subtitles().size(), plan.complete());
    }

    public MatchEndPlan matchEndPlan() { return matchEndPlan; }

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
            try {
                restoreParticipant(gamePlayer.id());
            } catch (RuntimeException failure) {
                if (session.phase() != MatchPhase.GAME_END) throw failure;
                Veiled.LOGGER.warn("Could not publish terminal life state for {}", gamePlayer.id(), failure);
            }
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
        notices.clear();
        noticeAttempts.clear();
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
            var packet = new ClientboundSoundPacket(sound, SoundSource.BLOCKS, origin.x, origin.y, origin.z, volume, pitch, seed);
            try { listener.connection.send(packet); }
            catch (RuntimeException failure) {
                Veiled.LOGGER.debug("Could not submit vote sound to {}", listener.getUUID(), failure);
            }
        }
    }

    public void splash(UUID id, String title, String subtitle) {
        splash(id, title, subtitle, "");
    }

    public void splash(UUID id, String title, String subtitle, String argument) {
        splash(id, title, subtitle, argument, net.methanium.veiled.network.notice.UiNoticePriority.INFORMATION, "information");
    }

    public void splash(UUID id, String title, String subtitle, String argument,
            net.methanium.veiled.network.notice.UiNoticePriority priority, String group) {
        retainSplash(id, new SplashPayload(title, subtitle, argument, duration(priority), priority, group,
            Long.toString(++nextEventId), session.matchId().value(), session.phase()));
    }

    private void retainSplash(UUID id, SplashPayload payload) {
        minecraft.requireOwnerThread();
        var player = minecraft.player(id);
        var manager = ServerRuntime.find(server);
        if (player == null || manager == null) return;
        notices.addLast(new PendingNotice(id, manager.spatialContexts().current(player), payload,
            server.getTickCount() + payload.durationTicks()));
    }

    public void publishNotices(long tick) {
        minecraft.requireOwnerThread();
        if (notices.isEmpty()) return;
        var manager = ServerRuntime.find(server);
        if (manager == null || manager.session() != session) {
            notices.clear();
            noticeAttempts.clear();
            return;
        }
        int remaining = Math.min(notices.size(), NOTICE_SENDS_PER_TICK);
        while (remaining-- > 0) {
            var notice = notices.removeFirst();
            var payload = notice.payload();
            var player = minecraft.player(notice.recipient());
            if (tick >= notice.expiresAt() || player == null
                    || !notice.context().equals(manager.spatialContexts().current(player))
                    || ("phase".equals(payload.group()) && payload.originPhase() != session.phase())) {
                noticeAttempts.forget(notice);
                continue;
            }
            if (!noticeAttempts.submit(notice, tick, () -> ServerPlayNetworking.send(player, payload)))
                notices.addLast(notice);
        }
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

    public void splashAll(String title, String subtitle, String argument,
            net.methanium.veiled.network.notice.UiNoticePriority priority, String group) {
        var payload = new SplashPayload(title, subtitle, argument, duration(priority), priority, group,
            Long.toString(++nextEventId), session.matchId().value(), session.phase());
        for (GamePlayer player : session.players()) retainSplash(player.id(), payload);
        var manager = net.methanium.veiled.server.ServerRuntime.find(server);
        if (manager != null) for (var entry : manager.observers().entries()) {
            if (entry.matchId().equals(session.matchId())) retainSplash(entry.playerId(), payload);
        }
    }
    @Override
    public void notice(UUID recipient, net.methanium.veiled.game.session.contract.MatchNotice notice) {
        splash(recipient, notice.titleKey(), notice.subtitleKey(), notice.argument(), priority(notice.kind()), notice.group());
    }

    @Override
    public void noticeAll(net.methanium.veiled.game.session.contract.MatchNotice notice) {
        splashAll(notice.titleKey(), notice.subtitleKey(), notice.argument(), priority(notice.kind()), notice.group());
    }

    private static UiNoticePriority priority(net.methanium.veiled.game.session.contract.MatchNotice.Kind kind) {
        return switch (kind) {
            case INFORMATION -> UiNoticePriority.INFORMATION;
            case PHASE -> UiNoticePriority.PHASE;
            case NOMINATION -> UiNoticePriority.NOMINATION;
            case ROLE_ASSIGNMENT -> UiNoticePriority.ROLE_ASSIGNMENT;
            case PUBLIC_DECLARATION -> UiNoticePriority.PUBLIC_DECLARATION;
            case LIFE_EVENT -> UiNoticePriority.LIFE_EVENT;
            case REQUIRED_CHOICE -> UiNoticePriority.REQUIRED_CHOICE;
            case GAME_END -> UiNoticePriority.GAME_END;
            case ERROR -> UiNoticePriority.ERROR;
        };
    }
}
