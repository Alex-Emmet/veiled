package net.methanium.veiled.client.diagnostics;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

final class ClientDiagnosticsCommands {
    private ClientDiagnosticsCommands() {}

    static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registries) -> {
            var root = ClientCommands.literal("veiled-diagnostics").executes(context -> {
                context.getSource().sendFeedback(Component.literal(ClientDiagnostics.status()));
                return 1;
            });
            root.then(ClientCommands.literal("status").executes(context -> {
                context.getSource().sendFeedback(Component.literal(ClientDiagnostics.status()));
                return 1;
            }));
            root.then(ClientCommands.literal("export").executes(context ->
                feedback(context.getSource(), ClientDiagnostics.exportLocal())));
            root.then(ClientCommands.literal("test-upload").executes(context ->
                feedback(context.getSource(), ClientDiagnostics.testUpload())));
            root.then(ClientCommands.literal("clear").executes(context ->
                feedback(context.getSource(), ClientDiagnostics.clearLocal())));
            var modes = ClientCommands.literal("mode");
            for (var mode : ClientDiagnosticsSettings.Mode.values()) {
                modes.then(ClientCommands.literal(mode.name().toLowerCase(Locale.ROOT)).executes(context ->
                    feedback(context.getSource(), ClientDiagnostics.mode(mode))));
            }
            root.then(modes);
            root.then(ClientCommands.literal("profile")
                .then(ClientCommands.literal("start").executes(context ->
                    feedback(context.getSource(), ClientDiagnostics.profile(true))))
                .then(ClientCommands.literal("stop").executes(context ->
                    feedback(context.getSource(), ClientDiagnostics.profile(false)))));
            dispatcher.register(root);
        });
    }

    private static int feedback(FabricClientCommandSource source, CompletableFuture<String> result) {
        result.thenAccept(message -> Minecraft.getInstance().execute(() ->
            source.sendFeedback(Component.literal(message))));
        return 1;
    }
}
