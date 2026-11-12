package net.methanium.veiled.telemetry;

import java.io.IOException;
import java.util.Properties;

public final class TelemetryBuild {
    private TelemetryBuild() {}
    public static TelemetryPolicy fromGameResource() throws IOException {
        var properties = new Properties();
        try (var input = TelemetryBuild.class.getResourceAsStream("/veiled-diagnostics-build.properties")) {
            if (input == null) throw new IOException("Missing telemetry metadata");
            properties.load(input);
        }
        String version = required(properties, "version"), build = required(properties, "build");
        String profile = required(properties, "profile"), environment = required(properties, "environment");
        if (!version.matches("[A-Za-z0-9._+-]+") || !build.matches("[A-Za-z0-9._+-]+")
                || !"1".equals(required(properties, "schema")) || !(profile.equals("development") || profile.equals("private-playtest"))
                || !environment.equals(profile) || (profile.equals("private-playtest") && build.equals("development")))
            throw new IllegalArgumentException("Invalid telemetry metadata");
        return new TelemetryPolicy(properties.getProperty("dsn", ""), "veiled@" + version + "+" + build,
            environment, profile.equals("private-playtest"), TelemetryLimits.defaults());
    }
    public static TelemetryPolicy fromServiceEnvironment() {
        return new TelemetryPolicy(requiredEnv("VEILED_RELAY_SENTRY_DSN"), requiredEnv("VEILED_RELAY_RELEASE"),
            requiredEnv("VEILED_RELAY_ENVIRONMENT"), true, TelemetryLimits.defaults());
    }
    private static String required(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing telemetry metadata: " + key);
        return value;
    }
    private static String requiredEnv(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing telemetry environment: " + key);
        return value;
    }
}
