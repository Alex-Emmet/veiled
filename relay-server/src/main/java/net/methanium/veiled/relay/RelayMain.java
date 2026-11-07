package net.methanium.veiled.relay;

import java.nio.file.Path;

public final class RelayMain {
    private RelayMain() {}
    public static void main(String[] args) throws Exception {
        if (args.length == 3 && args[0].equals("serve") && args[1].equals("--config")) {
            var config = RelayConfiguration.load(Path.of(args[2]));
            try (var server = new CatalogueServer(config); var transport = new RelayTransportServer(config)) {
                Thread hook = new Thread(() -> { transport.close(); server.close(); }, "relay-shutdown");
                Runtime.getRuntime().addShutdownHook(hook);
                try { server.await(); }
                finally {
                    try { Runtime.getRuntime().removeShutdownHook(hook); }
                    catch (IllegalStateException shuttingDown) { /* The shutdown hook owns cleanup. */ }
                }
            }
            return;
        }
        if (args.length == 6 && args[0].equals("catalogue") && args[1].equals("import")
                && args[2].equals("--release-dir") && args[4].equals("--config")) {
            var config = RelayConfiguration.load(Path.of(args[5]));
            new CatalogueStore(config.catalogueRoot()).importRelease(Path.of(args[3]));
            return;
        }
        throw new IllegalArgumentException("Usage: serve --config <file> | catalogue import --release-dir <directory> --config <file>");
    }
}
