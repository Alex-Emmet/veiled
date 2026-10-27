package net.methanium.veiled;

public final class TestServerProperties {
    private TestServerProperties() {}

    public static java.util.Properties ephemeralPort() {
        var properties = new java.util.Properties();
        // Fabric connects using the configured port, not the socket's actual bound port.
        try (var socket = new java.net.ServerSocket(0)) {
            properties.setProperty("server-port", Integer.toString(socket.getLocalPort()));
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        }
        return properties;
    }
}
