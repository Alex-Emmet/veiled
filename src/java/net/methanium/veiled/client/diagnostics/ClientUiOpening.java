package net.methanium.veiled.client.diagnostics;
import net.methanium.veiled.client.screen.inventory.VeiledScreen;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardScreen;
import net.methanium.veiled.client.screen.book.screen.BookSurface;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import java.util.*;
import net.methanium.veiled.client.*;
import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.debug.client.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

public final class ClientUiOpening {
    private record Scope(ClientRoomSession.Token connection, UUID epoch, UUID match) {}
    private static Attempt current;
    private static final class Attempt {
        final Scope scope = scope();
        final String surface, source;
        final UiOpenTimings.Start start = UiOpenTimings.captureStart();
        final UiOpenTimings timings = new UiOpenTimings(start);
        final ClientDiagnostics.WorkToken work = ClientDiagnostics.beginOperation(UUID.randomUUID(), start);
        Screen screen;
        String background = "unknown";
        Attempt(String surface, boolean cached) { this.surface = surface; source = cached ? "cached" : "pending"; }
    }
    private ClientUiOpening() {}
    private static Scope scope() {
        var room = ClientRoomState.view();
        var game = ClientGameState.view();
        return new Scope(ClientRoomSession.token(), room == null ? null : room.roomEpoch(), game == null ? null : game.matchId());
    }
    public static void begin(String surface, boolean cached) {
        finish(WorkOutcome.CANCELLED, "superseded");
        current = new Attempt(surface, cached);
    }
    public static void installed(Screen screen) {
        if (current == null) return;
        boolean matches = switch (current.surface) {
            case "book" -> screen instanceof BookSurface;
            case "shop" -> screen instanceof ShopScreen;
            case "setup" -> screen instanceof SetupDashboardScreen;
            case "inventory" -> screen instanceof VeiledScreen;
            default -> false;
        };
        if (!matches) { finish(WorkOutcome.CANCELLED, "user_cancelled"); return; }
        current.screen = screen;
        current.timings.mark(UiOpenTimings.Milestone.SCREEN_INSTALLED);
    }
    public static void requestSent(String surface) {
        if (current != null && current.surface.equals(surface)) current.timings.mark(UiOpenTimings.Milestone.REQUEST_SENT);
    }
    public static void accepted(String surface) {
        if (current != null && current.surface.equals(surface)) current.timings.mark(UiOpenTimings.Milestone.RESPONSE_ACCEPTED);
    }
    public static void background(Screen screen, String source) {
        if (!owns(screen)) return;
        current.background = source;
        current.timings.mark(UiOpenTimings.Milestone.BACKGROUND_EXTRACTED);
    }
    public static void content(Screen screen) {
        if (!owns(screen)) return;
        current.timings.mark(UiOpenTimings.Milestone.CONTENT_EXTRACTED);
        finish(WorkOutcome.COMPLETED, "ready");
    }
    private static boolean owns(Screen screen) { return current != null && current.screen == screen && current.scope.equals(scope()); }
    public static void tick(Minecraft client) {
        if (current == null) return;
        if (!current.scope.equals(scope())) finish(WorkOutcome.CANCELLED, "scope_changed");
        else if (System.nanoTime() - current.start.monotonicNanos() >= 15_000_000_000L) finish(WorkOutcome.TIMED_OUT, "timed_out");
    }
    public static void clear() { finish(WorkOutcome.CANCELLED, "scope_changed"); }
    private static void finish(WorkOutcome outcome, String reason) {
        var attempt = current;
        current = null;
        if (attempt == null) return;
        ClientDiagnostics.completeWork(DiagnosticStage.UI_OPEN, attempt.work, 1, outcome,
            outcome.recordsFailure() ? DiagnosticFailurePoint.UI_OPEN : null, null,
            Map.of("requested_surface", attempt.surface, "content_source", attempt.source,
                "background_source", attempt.background, "end_reason", reason), attempt.timings.measurements());
    }
}
