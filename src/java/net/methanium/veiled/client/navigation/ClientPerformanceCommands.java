package net.methanium.veiled.client.navigation;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceReportWriter;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

final class ClientPerformanceCommands {
    private ClientPerformanceCommands() {}

    static void register(WorldIoExecutor worker) {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registries) -> dispatcher.register(literal("veiled-client-performance")
            .then(literal("reset").executes(context -> {
                PerformanceRegistry.shared.reset();
                context.getSource().sendFeedback(Component.translatable("command.veiled.client_performance.reset"));
                return 1;
            }))
            .then(literal("export").executes(context -> {
                var snapshot = PerformanceRegistry.shared.snapshot();
                var directory = FabricLoader.getInstance().getGameDir().resolve("debug/veiled/performance-client");
                worker.supply(() -> PerformanceReportWriter.write(directory, snapshot))
                    .whenComplete((path, failure) -> Minecraft.getInstance().execute(() -> {
                        if (failure == null) context.getSource().sendFeedback(
                            Component.translatable("command.veiled.client_performance.report", path.toString()));
                        else context.getSource().sendError(Component.translatable("command.veiled.client_performance.export_failed"));
                    }));
                return 1;
            }))));
    }
}
