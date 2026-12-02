package net.methanium.veiled.client.observer;

import net.methanium.veiled.client.session.*;

import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.session.ClientMatchLifecycleState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.config.model.VeiledTicks;
import net.methanium.veiled.network.payload.match.MatchClientLifecycle;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;

public final class ClientChatAudience {
    private ClientChatAudience() {}

    public static void register() {
        ClientSendMessageEvents.ALLOW_CHAT.register(message -> {
            if (!transitioning()) return true;
            ClientUiState.showInteractionFeedback(Component.translatable("message.veiled.chat.transition"), VeiledTicks.seconds(3));
            return false;
        });
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof ChatScreen)) return;
            ScreenEvents.afterExtract(screen).register((current, graphics, mouseX, mouseY, tickProgress) -> {
                if (client.gui.screen() != current) return;
                String text = current.children().stream().filter(EditBox.class::isInstance)
                    .map(EditBox.class::cast).map(EditBox::getValue).findFirst().orElse("");
                var destination = destination(text);
                if (destination != null) {
                    graphics.text(client.font,
                        client.font.plainSubstrByWidth(destination.getString(), Math.max(1, current.width - 8)),
                        4, current.height - 26, 0xFFA0A0A0, false);
                    if (!transitioning() && !ClientAudienceState.observing())
                        net.methanium.veiled.client.onboarding.OnboardingExposure.chatAudienceVisible();
                }
            });
        });
    }

    private static boolean transitioning() {
        var context = ClientSpatialState.context();
        boolean matchContext = context != null && context.kind() == SpatialContextKind.MATCH;
        var level = Minecraft.getInstance().level;
        return context != null && context.kind() == SpatialContextKind.LOBBY_RECOVERY
            || ClientAudienceState.observing() && !ClientAudienceState.inObservedMatch()
            || matchContext && (level == null || !context.dimension().equals(level.dimension().identifier().toString()))
            || ClientMatchLifecycleState.returningToLobby()
                && (matchContext || ClientAudienceState.inMatchDimension() || ClientAudienceState.observing());
    }

    private static Component destination(String text) {
        if (text.startsWith("/")) return null;
        if (transitioning()) return Component.translatable("message.veiled.chat.transition");
        var lifecycle = ClientMatchLifecycleState.current();
        if (lifecycle == null && ClientSpatialState.context() == null && !ClientAudienceState.observing()) return null;
        String target = text.startsWith("!") ? "public"
            : ClientAudienceState.inObservedMatch() ? "observers"
            : lifecycle != null && lifecycle.lifecycle() == MatchClientLifecycle.WAITING ? "lobby" : "nearby";
        return Component.translatable("message.veiled.chat.destination." + target);
    }
}
