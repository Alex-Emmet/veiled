package net.methanium.veiled.command.diagnostics;

import net.methanium.veiled.command.*;

import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.methanium.veiled.debug.performance.*;

public final class PerformanceCommands {
    private PerformanceCommands() {}
    public static void register(com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> root) {
        var performance = Commands.literal("performance").requires(CommandAccess::administrator);
        for (String name : java.util.List.of("summary", "acoustics", "navigation")) {
            performance.then(Commands.literal(name).executes(context -> CommandRunner.run(context, "Show performance", () ->
                CommandOutput.sendDiagnostics(context.getSource(), PerformanceReportWriter.summary(
                    PerformanceRegistry.shared.snapshot(), switch (name) {
                        case "acoustics" -> "ACOUSTIC";
                        case "navigation" -> "NAVIGATION";
                        default -> "";
                    })))));
        }
        performance.then(Commands.literal("startup").executes(context -> CommandRunner.run(context, "Show startup trace", () -> {
            var traces = PerformanceRegistry.shared.snapshot().startups();
            CommandOutput.send(context.getSource(), traces.isEmpty() ? "No completed startup." : traces.getLast().toString());
        })));
        performance.then(Commands.literal("source-retention").executes(context -> CommandRunner.run(context, "Observe source retention", () -> {
            var source = context.getSource();
            var work = net.methanium.veiled.server.ServerRuntime.get(source.getServer()).maps().observeSourceRetention();
            if (!work.admitted()) {
                CommandOutput.send(source, "Source retention observation was not admitted; cursor unchanged.");
                return;
            }
            work.completion().whenComplete((report, failure) -> source.getServer().execute(() -> {
                if (failure != null) CommandOutput.send(source, "Source retention observation failed: " + failure.getMessage());
                else {
                    var lines = new java.util.ArrayList<String>();
                    lines.add(report.detail() + "; next=" + report.next() + "; sweep-completed=" + report.sweepCompleted()
                        + "; deferred=" + report.deferred() + "; elapsed-ns=" + report.elapsedNanos());
                    report.observations().forEach(row -> lines.add(row.phase() + " " + row.identity()
                        + "; historical-candidate=" + row.historicalCandidate() + "; blocked=" + row.blockedReasons()
                        + (row.candidateReason() == null ? "" : "; candidate-reason=" + row.candidateReason())
                        + (row.estimatedReclaimableBytes() == null ? "" : "; estimated-bytes=" + row.estimatedReclaimableBytes())));
                    CommandOutput.sendDiagnostics(source, lines);
                }
            }));
        })));
        performance.then(Commands.literal("reset").executes(context -> CommandRunner.run(context, "Reset performance", () -> {
            PerformanceRegistry.shared.reset();
            CommandOutput.send(context.getSource(), "Performance observations reset.");
        })));
        performance.then(Commands.literal("tracing").then(Commands.argument("enabled", com.mojang.brigadier.arguments.BoolArgumentType.bool())
            .executes(context -> CommandRunner.run(context, "Configure detailed tracing", () ->
                PerformanceRegistry.shared.detailed(com.mojang.brigadier.arguments.BoolArgumentType.getBool(context, "enabled"))))));
        performance.then(Commands.literal("export").executes(context -> CommandRunner.run(context, "Export performance", () -> {
            var snapshot = PerformanceRegistry.shared.snapshot();
            var source = context.getSource();
            net.methanium.veiled.server.ServerRuntime.get(source.getServer()).runtimeDiagnostics().exportPerformance(snapshot)
                .whenComplete((path, failure) -> source.getServer().execute(() -> CommandOutput.send(source,
                    failure == null ? "Performance report: " + path : "Performance export failed: " + failure.getMessage())));
        })));
        root.then(Commands.literal("debug").then(performance));
    }
}
