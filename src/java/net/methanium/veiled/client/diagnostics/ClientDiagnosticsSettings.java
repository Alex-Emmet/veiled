package net.methanium.veiled.client.diagnostics;

import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.Locale;
import java.util.Properties;

/** A DSN configures a destination, never consent. LOCAL is the default. */
public record ClientDiagnosticsSettings(Mode mode, String sentryDsn) {
    public enum Mode {
        OFF, LOCAL, ERRORS, DIAGNOSTICS;
        public boolean remote() { return this == ERRORS || this == DIAGNOSTICS; }
    }

    public ClientDiagnosticsSettings {
        java.util.Objects.requireNonNull(mode);
        sentryDsn = sentryDsn == null ? "" : sentryDsn.strip();
        if (!sentryDsn.isEmpty()) {
            URI uri = URI.create(sentryDsn);
            int port = uri.getPort();
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null
                    // The SDK parses these fields without URI percent-decoding.
                    || uri.getRawUserInfo() == null || !uri.getRawUserInfo().matches("[A-Za-z0-9]+")
                    || uri.getRawPath() == null || !uri.getRawPath().matches("/(?:[A-Za-z0-9_-]+/)*[0-9]+")
                    || port != -1 && (port < 1 || port > 65535)
                    || uri.getRawAuthority().endsWith(":")
                    || uri.getQuery() != null || uri.getFragment() != null)
                throw new IllegalArgumentException("Expected an HTTPS Sentry DSN with a public key and numeric project");
        }
    }

    public ClientDiagnosticsSettings withMode(Mode next) { return new ClientDiagnosticsSettings(next, sentryDsn); }

    public static ClientDiagnosticsSettings load(Path path) throws IOException {
        if (!Files.exists(path)) {
            var defaults = new ClientDiagnosticsSettings(Mode.LOCAL, "");
            defaults.save(path);
            return defaults;
        }
        Properties values = new Properties();
        try (var input = Files.newInputStream(path)) { values.load(input); }
        return new ClientDiagnosticsSettings(
            Mode.valueOf(values.getProperty("mode", "local").toUpperCase(Locale.ROOT)),
            values.getProperty("sentryDsn", ""));
    }

    public void save(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        Properties values = new Properties();
        values.setProperty("mode", mode.name().toLowerCase(Locale.ROOT));
        values.setProperty("sentryDsn", sentryDsn);
        Path temporary = Files.createTempFile(path.getParent(), "client-diagnostics-", ".tmp");
        try {
            try (var output = Files.newOutputStream(temporary)) {
                values.store(output, "LOCAL stores bounded diagnostic reports on this computer. "
                    + "ERRORS uploads sanitized errors; DIAGNOSTICS also uploads sampled world-frame stalls. "
                    + "A DSN alone never enables uploads. Restart after editing the DSN.");
            }
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temporary); }
    }
}
