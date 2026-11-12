package net.methanium.veiled.telemetry;

import java.net.URI;
import java.util.Objects;

public record TelemetryPolicy(String dsn, String release, String environment, boolean privatePlaytest, TelemetryLimits limits) {
    public TelemetryPolicy {
        Objects.requireNonNull(dsn); Objects.requireNonNull(limits);
        if (release == null || !release.matches("[A-Za-z0-9@._+\\-]+") || environment == null || !environment.matches("[A-Za-z0-9._-]+"))
            throw new IllegalArgumentException("Invalid telemetry metadata");
        if (privatePlaytest || !dsn.isEmpty()) {
            URI uri = URI.create(dsn);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() == null
                    || !uri.getRawUserInfo().matches("[A-Za-z0-9]+") || uri.getRawPath() == null
                    || !uri.getRawPath().matches("/(?:[A-Za-z0-9_-]+/)*[0-9]+") || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535 || uri.getRawAuthority().endsWith(":"))
                throw new IllegalArgumentException("Invalid telemetry destination");
        }
    }
    public boolean errorsEnabled() { return true; }
    public boolean performanceEnabled() { return true; }
}
