package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.screen.LiveVeiledScreen;
import net.methanium.veiled.client.screen.GameResultScreen;
import net.methanium.veiled.network.payload.GameViewPayload;
import net.methanium.veiled.network.payload.SessionEndedPayload;
import net.methanium.veiled.network.payload.ActionResultPayload;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.payload.HandStatePayload;
import net.methanium.veiled.network.payload.SplashPayload;
import net.methanium.veiled.network.payload.RoleSetupPayload;
import net.methanium.veiled.client.screen.RoleSetupScreen;
import net.methanium.veiled.client.screen.RoleInfoScreen;
import net.minecraft.client.gui.screens.Screen;

public final class VeiledClientNetworking {
    private VeiledClientNetworking() {}

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.MapEditorOverlayPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var view = ClientMapEditorState.view();
                if (view != null && view.sessionId().equals(payload.sessionId())) ClientMapEditorState.overlay(payload.overlay(), payload.enabled());
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.BookReferencePayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (!ClientBookReferenceState.update(payload.view())) return;
                if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.BookAndLetterScreen screen) {
                    screen.refreshFromView();
                }
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.MapEditorViewPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientMapEditorState.update(payload.view())));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.MapEditorClosedPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientMapEditorState.close(payload.sessionId())));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.GameSettingsPayload.TYPE, (payload, context) ->
            context.client().execute(() -> {
                if (!ClientGameSettingsState.update(payload.view())) return;
                Screen current = context.client().gui.screen();
                if (payload.open()) context.client().gui.setScreen(new net.methanium.veiled.client.screen.GameSettingsScreen());
                else if (current instanceof net.methanium.veiled.client.screen.GameSettingsScreen screen) screen.refresh();
            }));
        ClientPlayNetworking.registerGlobalReceiver(RoleSetupPayload.TYPE, (payload, context) ->
            context.client().execute(() -> {
                if (!ClientRoleSetupState.update(payload.view())) return;
                Screen current = context.client().gui.screen();
                if (payload.open()) context.client().gui.setScreen(new RoleSetupScreen());
                else if (current instanceof RoleSetupScreen screen) screen.refresh();
                else if (current instanceof RoleInfoScreen info) info.refreshFromView();
            }));
        ClientPlayNetworking.registerGlobalReceiver(
            HandStatePayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                ClientHandState.set(payload.playerId(), payload.state())
            )
        );
        ClientPlayNetworking.registerGlobalReceiver(
            GameViewPayload.TYPE,
            (payload, context) -> {
                PlayerGameView view = payload.view();
                context.client().execute(() -> {
                    ClientGameState.update(view);
                    if (context.client().gui.screen() instanceof LiveVeiledScreen live) {
                        live.refreshFromView();
                    }
                });
            }
        );
        ClientPlayNetworking.registerGlobalReceiver(
            SessionEndedPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (ClientGameState.view() == null
                        || !ClientGameState.view().matchId().equals(payload.matchId())) return;
                ClientUiState.clear(context.client());
                ClientGameState.clearLiveSession();
                if (ClientGameState.lastResult() != null) context.client().gui.setScreen(new GameResultScreen());
            })
        );
        ClientPlayNetworking.registerGlobalReceiver(
            ActionResultPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (!payload.success()) {
                    ClientUiState.showPopup(
                        Component.translatableWithFallback(
                            "error.veiled." + payload.reason().toLowerCase(java.util.Locale.ROOT),
                            Component.translatable("error.veiled.action_rejected").getString()),
                        actionRejectedPopupTicks()
                    );
                    if (context.client().gui.screen() instanceof LiveVeiledScreen live) live.actionRejected(payload.action());
                }
            })
        );
        ClientPlayNetworking.registerGlobalReceiver(SplashPayload.TYPE, (payload, context) ->
            context.client().execute(() -> ClientUiState.showSplash(
                payload.argument().isBlank() ? Component.translatable(payload.titleKey())
                    : Component.translatable(payload.titleKey(), payload.argument().startsWith("role.veiled.")
                        ? Component.translatable(payload.argument()) : Component.literal(payload.argument())),
                payload.subtitleKey().isBlank() ? Component.empty() : Component.translatable(payload.subtitleKey()),
                payload.durationTicks())));
    }

    private static long actionRejectedPopupTicks() {
        PlayerGameView view = ClientGameState.view();
        return view == null || view.clientTiming() == null
            ? net.methanium.veiled.config.VeiledTicks.seconds(2)
            : view.clientTiming().actionRejectedPopupTicks();
    }
}
