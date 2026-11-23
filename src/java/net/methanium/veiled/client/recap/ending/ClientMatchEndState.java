package net.methanium.veiled.client.recap.ending;

import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.recap.MatchEndPayload;
import net.methanium.veiled.network.recap.MatchEndContentPayload;
import net.methanium.veiled.network.recap.RecapCodec;
import net.methanium.veiled.presentation.recap.ending.MatchEndPlan;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class ClientMatchEndState {
    private static MatchEndPayload sample;
    private static MatchRecap recap;
    private static final MatchEndReadProgress READ_PROGRESS = new MatchEndReadProgress();
    private static long requestedAtTick = Long.MIN_VALUE;
    private ClientMatchEndState() {}

    public static void receive(MatchEndPayload next) {
        if (net.methanium.veiled.client.session.ClientMatchLifecycleState.leaving(next.match())) return;
        var room = ClientRoomState.view();
        if (room == null || !room.roomEpoch().equals(next.room())) return;
        var view = ClientGameState.view();
        boolean participant = next.admission() == null && view != null && view.matchId().equals(next.match())
            && view.phase() == MatchPhase.GAME_END;
        boolean observer = next.admission() != null && next.match().equals(ClientAudienceState.matchId())
            && next.admission().equals(ClientAudienceState.observerSessionId()) && ClientAudienceState.view() != null
            && ClientAudienceState.view().match().phase() == MatchPhase.GAME_END;
        if (!participant && !observer) return;
        net.methanium.veiled.client.session.ClientFeatureLifecycles.matchEnding(next.match());
        if (sample != null && (!sample.room().equals(next.room()) || !sample.match().equals(next.match())
                || !java.util.Objects.equals(next.admission(), sample.admission()))) clear();
        if (sample != null && sample.match().equals(next.match())) {
            if (next.elapsedTicks() <= sample.elapsedTicks() || !next.contentHash().equals(sample.contentHash())
                    || next.titleOffset() != sample.titleOffset() || next.firstEntryOffset() != sample.firstEntryOffset()
                    || next.entryGapTicks() != sample.entryGapTicks() || next.durationTicks() != sample.durationTicks()
                    || !java.util.Objects.equals(next.admission(), sample.admission())) return;
            sample = next;
            acceptClock(next);
            if (canRead(Minecraft.getInstance())) credit(System.nanoTime());
            else READ_PROGRESS.reset();
            return;
        }
        recap = null;
        sample = next;
        acceptClock(next);
        if (next.purpose() == MatchEndPayload.Purpose.LIVE) Minecraft.getInstance().getSoundManager().play(
            net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0F));
    }

    private static void acceptClock(MatchEndPayload sample) {
        long lastReveal = sample.entryCount() == 0 ? sample.titleOffset()
            : sample.firstEntryOffset() + (sample.entryCount() - 1L) * sample.entryGapTicks();
        net.methanium.veiled.client.voice.ClientVoiceMixState.playback(sample.room(), sample.match(),
            lastReveal == 0 ? 1 : Math.clamp((double) sample.elapsedTicks() / lastReveal, 0, 1));
    }

    public static void content(MatchEndContentPayload content) {
        if (sample == null || !sample.room().equals(content.room()) || !sample.match().equals(content.match())
                || !java.util.Objects.equals(sample.admission(), content.admission())
                || !sample.contentHash().equals(content.contentHash())) return;
        var decoded = decode(content);
        if (decoded != null && decoded.story().subtitles().size() == sample.entryCount()
                && decoded.winningTeam() == sample.winningTeam()) recap = decoded;
    }

    public static void tick() {
        if (sample == null) return;
        var client = Minecraft.getInstance();
        if (!canRead(client)) READ_PROGRESS.reset();
        if (recap != null) return;
        if (client.player == null || client.level == null) return;
        long now = client.level.getGameTime();
        if (requestedAtTick != Long.MIN_VALUE && now - requestedAtTick < 20) return;
        requestedAtTick = now;
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
            new net.methanium.veiled.network.recap.RequestMatchEndContentPayload(sample.room(), sample.match(), sample.admission(), sample.contentHash()));
    }

    private static long lastRevealOffset() {
        if (recap == null || recap.story().subtitles().isEmpty()) return sample.titleOffset();
        try { return Math.addExact(sample.firstEntryOffset(), Math.multiplyExact(
            recap.story().subtitles().size() - 1L, sample.entryGapTicks())); }
        catch (ArithmeticException invalid) { return Long.MAX_VALUE; }
    }

    private static MatchRecap decode(MatchEndContentPayload payload) {
        try {
            byte[] content = payload.content();
            var hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
            if (!hash.equals(payload.contentHash())) return null;
            var decoded = RecapCodec.decode(content);
            return decoded.matchId().equals(payload.match()) && decoded.story().subtitles().size() <= MatchEndPlan.MAX_ENTRIES
                ? decoded : null;
        } catch (IllegalArgumentException | java.security.NoSuchAlgorithmException ignored) { return null; }
    }

    public static void clear() {
        net.methanium.veiled.client.hud.ending.MatchEndHud.reset();
        sample = null;
        recap = null;
        requestedAtTick = Long.MIN_VALUE;
        READ_PROGRESS.reset();
    }

    public static void render(GuiGraphicsExtractor graphics) {
        if (sample == null) return;
        var view = ClientGameState.view();
        boolean participant = sample.admission() == null && view != null && view.matchId().equals(sample.match())
            && view.phase() == MatchPhase.GAME_END;
        boolean observer = sample.admission() != null && sample.match().equals(ClientAudienceState.matchId())
            && sample.admission().equals(ClientAudienceState.observerSessionId()) && ClientAudienceState.view() != null
            && ClientAudienceState.view().match().phase() == MatchPhase.GAME_END;
        if (!participant && !observer) { clear(); return; }
        var client = Minecraft.getInstance();
        if (!canRead(client)) {
            READ_PROGRESS.reset();
            return;
        }
        long now = System.nanoTime();
        boolean visible = net.methanium.veiled.client.hud.ending.MatchEndHud.render(graphics, sample, recap);
        if (visible) {
            READ_PROGRESS.render(sample.elapsedTicks(), now);
            credit(now);
        } else READ_PROGRESS.reset();
    }

    private static boolean canRead(Minecraft client) {
        return client.gui.screen() == null && client.getWindow().isFocused() && !client.isPaused();
    }

    private static void credit(long now) {
        if (recap == null || !sample.complete()
                || !READ_PROGRESS.complete(sample.elapsedTicks(), lastRevealOffset(), sample.durationTicks(), now)) return;
        net.methanium.veiled.client.recap.ClientMatchRecapStore.creditLiveSummary(
            new net.methanium.veiled.presentation.recap.model.RecapKey(sample.room(), sample.match()),
            sample.contentHash(), sample.admission(), recap);
        READ_PROGRESS.reset();
    }

    public static boolean scroll(double amount) {
        return sample != null && Minecraft.getInstance().gui.screen() == null
            && net.methanium.veiled.client.hud.ending.MatchEndHud.scroll(amount);
    }
}
