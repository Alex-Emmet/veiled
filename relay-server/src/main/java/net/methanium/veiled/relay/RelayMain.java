package net.methanium.veiled.relay;

import java.nio.file.Path;

public final class RelayMain {
    private RelayMain() {}
    public static void main(String[] args) throws Exception {
        if (args.length == 3 && args[0].equals("serve") && args[1].equals("--config")) {
            var config = RelayConfiguration.load(Path.of(args[2]));
            try (var supervisor=new ServiceSupervisor()) {
                var server = new CatalogueServer(config); supervisor.watch("catalogue",server);
                var transport = new RelayTransportServer(config); supervisor.watch("transport",transport);
                server.serviceReady(supervisor::ready);
                server.serviceDetails(() -> java.util.Map.of("catalogue",server.ready(),"transport",transport.ready(),"admission",transport.admissionCounts(),"contract",net.methanium.veiled.hosting.protocol.HostingProtocol.RELAY));
                Thread hook = new Thread(supervisor::close, "relay-shutdown");
                Runtime.getRuntime().addShutdownHook(hook);
                try { supervisor.await(); }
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
