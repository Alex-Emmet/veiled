package net.methanium.veiled.client.diagnostics;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.telemetry.TelemetryHub;
import net.minecraft.CrashReport;
import net.minecraft.client.Minecraft;

@SuppressWarnings("UnstableApiUsage")
public final class ClientCrashTelemetryGameTest implements FabricClientGameTest {
    private static final String PRIVATE_MESSAGE = "veiled-fixture-private-crash-message";

    @Override public void runTest(ClientGameTestContext context) {
        if (!TelemetryHub.policy().dsn().isEmpty()) throw new AssertionError("Crash test requires local telemetry policy");
        try {
            var boundary = Minecraft.class.getDeclaredMethod("saveReport", File.class, CrashReport.class, int.class);
            if (boundary.getReturnType() != int.class || Arrays.stream(Minecraft.class.getDeclaredMethods())
                    .noneMatch(method -> method.getName().endsWith("veiled$recordCrash")))
                throw new AssertionError("The running Minecraft client lacks the crash report mixin");
            context.runOnClient(client -> {
                var failure = new IllegalStateException(PRIVATE_MESSAGE);
                ClientDiagnostics.crash(failure);
                ClientDiagnostics.crash(failure);
            });
            int found = 0;
            try (var paths = Files.walk(Path.of(".veiled", "telemetry-outbox"))) {
                for (Path path : paths.filter(file -> file.getFileName().toString().contains("-TERMINAL-")).toList()) {
                    String envelope = Files.readString(path);
                    if (!envelope.contains("veiled.minecraft.crash_report")) continue;
                    if (!envelope.contains("\"handled\":false") || envelope.contains(PRIVATE_MESSAGE))
                        throw new AssertionError("Terminal evidence does not preserve the handled flag and privacy boundary");
                    found++;
                }
            }
            if (found != 1) throw new AssertionError("Expected one terminal envelope, found " + found);
        } catch (IOException | ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
}
