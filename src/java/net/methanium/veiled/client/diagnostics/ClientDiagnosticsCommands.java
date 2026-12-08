package net.methanium.veiled.client.diagnostics;

import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.client.atmosphere.scene.IrisOpticalScene;
import net.methanium.veiled.infrastructure.compat.IrisAdapterPolicy;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

final class ClientDiagnosticsCommands {
    private ClientDiagnosticsCommands() {}

    // These local maintenance commands are available only when development controls are enabled.
    static void register() {
        if (!FabricLoader.getInstance().isDevelopmentEnvironment()
                || !Boolean.getBoolean("veiled.developmentControls")) return;
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registries) -> {
            var root = ClientCommands.literal("veiled-diagnostics").executes(context -> {
                context.getSource().sendFeedback(Component.literal(ClientDiagnostics.status()));
                return 1;
            });
            root.then(ClientCommands.literal("status").executes(context -> {
                context.getSource().sendFeedback(Component.literal(ClientDiagnostics.status()));
                return 1;
            }));
            if (IrisAdapterPolicy.isPinned()) {
                root.then(ClientCommands.literal("shader-coverage").executes(context -> {
                    context.getSource().sendFeedback(Component.literal(IrisOpticalScene.localCoverageReport()));
                    return 1;
                }));
            }
            root.then(ClientCommands.literal("export").executes(context ->
                feedback(context.getSource(), ClientDiagnostics.exportLocal())));
            root.then(ClientCommands.literal("test-upload").executes(context ->
                feedback(context.getSource(), ClientDiagnostics.testUpload())));
            root.then(ClientCommands.literal("report-snapshot").executes(context ->
                feedback(context.getSource(), ClientDiagnostics.reportIssue())));
            root.then(ClientCommands.literal("clear").executes(context ->
                feedback(context.getSource(), ClientDiagnostics.clearLocal())));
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
