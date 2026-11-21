package net.methanium.veiled.server.lifecycle;

import java.util.List;

/** Runs the named shutdown sequence while retaining failures from independent steps. */
public final class ServerShutdown {
    public record Steps(Runnable roster, Runnable beginLobby, Runnable cartography, Runnable panorama, Runnable assets,
            Runnable waitingVoice, Runnable exports, Runnable match, Runnable recaps, Runnable evacuate,
            Runnable drainTutorial, Runnable drainRoster, Runnable finishLobby, Runnable locator,
            Runnable voice, Runnable mapStorage, Runnable worlds,
            Runnable hostedMap, Runnable configuration, Runnable voiceRoutes, Runnable queuedTasks) {}
    private ServerShutdown() {}

    public static void run(Steps steps) {
        RuntimeException aggregate = null;
        for (var step : List.of(steps.roster(), steps.beginLobby(), steps.cartography(), steps.panorama(), steps.assets(),
                steps.waitingVoice(), steps.exports(), steps.match(), steps.recaps(), steps.evacuate(),
                steps.drainTutorial(), steps.drainRoster(), steps.finishLobby(),
                steps.locator(), steps.voice(), steps.mapStorage(), steps.worlds(), steps.hostedMap(), steps.configuration(),
                steps.voiceRoutes(), steps.queuedTasks())) {
            try { step.run(); }
            catch (RuntimeException failure) {
                if (aggregate == null) aggregate = new RuntimeException("Veiled cleanup failed");
                aggregate.addSuppressed(failure);
            }
        }
        if (aggregate != null) throw aggregate;
    }
}
