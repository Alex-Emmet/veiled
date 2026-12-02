package net.methanium.veiled.server.match;

import java.util.ArrayDeque;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.atmosphere.ShaderAtmospherePayload;
import net.methanium.veiled.server.admin.NextMatchRoleAssignments;
import net.methanium.veiled.server.lifecycle.ActiveMatch;

public final class MatchActivationPublication {
    public record Output(Runnable bookChanged, Consumer<NextMatchRoleAssignments.Snapshot> consumeRoles,
            Consumer<UUID> activated, Supplier<CompletableFuture<ShaderAtmospherePayload>> prepareAtmosphere,
            Consumer<ShaderAtmospherePayload> publishAtmosphere) {}

    private final GameSession session;
    private final ArrayDeque<Runnable> steps = new ArrayDeque<>();
    private long retryAt;

    public MatchActivationPublication(Output output, GameSession session, Set<UUID> participants,
            NextMatchRoleAssignments.Snapshot rolePins, ShaderAtmospherePayload atmosphere, Runnable refreshVoice, boolean terminal) {
        this.session = session;
        steps.add(() -> output.consumeRoles().accept(rolePins));
        steps.add(output.bookChanged());
        steps.add(() -> session.views().refreshActionBindings(participants));
        steps.add(session.views()::publishAll);
        steps.add(() -> output.publishAtmosphere().accept(atmosphere));
        steps.add(refreshVoice);
        if (!terminal) steps.add(() -> {
            if (session.phase() != MatchPhase.GAME_END) output.activated().accept(session.matchId().value());
        });
    }

    public boolean advance(ActiveMatch active, long tick) {
        if (active == null || active.session() != session) return true;
        if (tick < retryAt) return false;
        try {
            while (!steps.isEmpty()) {
                steps.getFirst().run();
                steps.removeFirst();
            }
            return true;
        } catch (RuntimeException failure) {
            retryAt = tick + 20;
            Veiled.LOGGER.warn("Could not publish activation for match {}", session.matchId(), failure);
            return false;
        }
    }
}
