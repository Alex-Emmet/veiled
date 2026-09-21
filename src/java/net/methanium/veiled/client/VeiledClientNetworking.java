package net.methanium.veiled.client;

import com.google.gson.Gson;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.screen.VeiledScreen;
import net.methanium.veiled.network.payload.GameViewPayload;
import net.methanium.veiled.network.payload.OpenGameScreenPayload;
import net.methanium.veiled.network.payload.SessionEndedPayload;
import net.methanium.veiled.network.payload.ActionResultPayload;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.network.view.PlayerGameView;

public final class VeiledClientNetworking {
    private VeiledClientNetworking() {}

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(
            GameViewPayload.TYPE,
            (payload, context) -> {
                PlayerGameView view = new Gson().fromJson(payload.json(), PlayerGameView.class);
                context.client().execute(() -> ClientGameState.update(view));
            }
        );
        ClientPlayNetworking.registerGlobalReceiver(
            OpenGameScreenPayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                context.client().gui.setScreen(new VeiledScreen())
            )
            );
        ClientPlayNetworking.registerGlobalReceiver(
            SessionEndedPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                ClientUiState.clear(context.client());
                ClientGameState.clear();
            })
        );
        ClientPlayNetworking.registerGlobalReceiver(
            ActionResultPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (!payload.success()) {
                    ClientUiState.showPopup(
                        Component.literal(payload.action() + " rejected: " + payload.reason()),
                        40
                    );
                }
            })
        );
    }
}
