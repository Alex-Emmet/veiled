package net.methanium.veiled.relay;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.telemetry.*;

public final class RelayMain {
    private static final String RETENTION_USAGE = "catalogue retention --config <file> [--retain <digest>]... [--online] [--apply]";

    private RelayMain() {}
    private static final class RelayRun implements AutoCloseable {
        private final ServiceSupervisor supervisor = new ServiceSupervisor(this::reportCleanupFailure);
        private final AtomicReference<CloseAttempt> shutdown = new AtomicReference<>();
        private final TelemetryRuntime telemetry;
        private final long shutdownMillis;
        private ServiceSupervisor.Service startupService;
        private volatile RelayTransportServer transport;
        private final CatalogueTelemetry catalogueTelemetry = new CatalogueTelemetry(this::reportCatalogueFailure);

        private RelayRun() {
            TelemetryRuntime runtime = null;
            long timeout = TelemetryLimits.defaults().shutdownMillis();
            try {
                var policy = TelemetryBuild.fromServiceEnvironment();
                timeout = policy.limits().shutdownMillis();
                runtime = new TelemetryRuntime(policy, Path.of(".veiled", "relay-telemetry-outbox"), null, ignored -> close());
            } catch (RuntimeException | LinkageError failure) {
                System.err.println("Relay telemetry configuration failed");
            }
            telemetry = runtime;
            shutdownMillis = timeout;
        }

        void serve(RelayConfiguration config) throws Exception {
            startupService = ServiceSupervisor.Service.CATALOGUE;
            var catalogue = new CatalogueServer(config, catalogueTelemetry);
            supervisor.watch(startupService, catalogue);
            startupService = ServiceSupervisor.Service.TRANSPORT;
            var opened = new RelayTransportServer(config);
            supervisor.watch(startupService, opened);
            transport = opened;
            startupService = null;
            if (telemetry != null) {
                telemetry.windowSource(this::windows);
                telemetry.submit(TelemetryObservation.info("relay.started", Map.of()));
            }
            catalogue.serviceReady(supervisor::ready);
            catalogue.serviceDetails(() -> Map.of("catalogue", catalogue.ready(), "transport", transport.ready(),
                "admission", transport.admissionCounts(), "contract", net.methanium.veiled.hosting.protocol.HostingProtocol.RELAY));
            supervisor.await();
        }

        private java.util.List<TelemetryRecord> windows() {
            var records = new java.util.ArrayList<TelemetryRecord>(catalogueTelemetry.drain());
            if (transport != null) records.addAll(transport.telemetryWindows());
            return records;
        }

        private void reportFailure(Throwable failure) {
            ServiceSupervisor.Service service = startupService;
            ServiceSupervisor.Operation phase = ServiceSupervisor.Operation.START;
            if (service == null) {
                phase = ServiceSupervisor.Operation.SUPERVISE;
                var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
                for (int depth = 0; failure != null && depth < 6 && seen.add(failure); depth++) {
                    if (failure instanceof ServiceSupervisor.MandatoryServiceStopped stopped) {
                        service = stopped.service();
                        break;
                    }
                    if (!(failure instanceof java.util.concurrent.CompletionException || failure instanceof java.util.concurrent.ExecutionException)) break;
                    if (failure.getCause() == null) break;
                    failure = failure.getCause();
                }
            }
            report("relay.supervisor.failed", CaptureOrigin.TERMINAL_SERVICE_FAILURE, service, phase, failure);
        }

        private void reportCleanupFailure(ServiceSupervisor.Service service, Throwable failure) {
            report("relay.supervisor.failed", CaptureOrigin.HANDLED_FAILURE, service, ServiceSupervisor.Operation.CLOSE, failure);
        }

        private void reportCatalogueFailure(CatalogueObservations.Route route, Throwable failure) {
            if (telemetry != null) telemetry.reportFailure("relay.catalogue.failure", CaptureOrigin.HANDLED_FAILURE,
                Map.of("component", "relay", "service", "CATALOGUE", "relay_operation", "SERVE", "route", route.name()), failure, null);
        }

        private void report(String category, CaptureOrigin origin, ServiceSupervisor.Service service,
                ServiceSupervisor.Operation operation, Throwable failure) {
            if (telemetry == null || failure == null) return;
            var context = new java.util.HashMap<>(Map.of("component", "relay", "relay_operation", operation.name()));
            if (service != null) context.put("service", service.name());
            telemetry.reportFailure(category, origin, context, failure, null);
        }

        @Override public void close() {
            var attempt = shutdown.updateAndGet(current -> current == null
                ? new CloseAttempt(ShutdownDeadline.afterMillis(shutdownMillis, System::nanoTime)) : current);
            if (attempt.tryBeginOwnerQuiescence()) {
                supervisor.requestStop().whenComplete((ignored, failure) -> {
                    if (failure == null && telemetry != null && !attempt.deadline().expired()) {
                        try { windows().forEach(telemetry::submit); }
                        catch (RuntimeException | LinkageError schema) { telemetry.schemaRejected(); }
                    }
                    attempt.completeOwnerQuiescence(failure == null ? OwnerQuiescenceOutcome.COMPLETED : OwnerQuiescenceOutcome.INCOMPLETE);
                });
            } else supervisor.requestStop();
            attempt.finish(telemetry);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 3 && args[0].equals("serve") && args[1].equals("--config")) {
            var config = RelayConfiguration.load(Path.of(args[2]));
            try (var run = new RelayRun()) {
                var hook = new Thread(run::close, "relay-shutdown");
                Runtime.getRuntime().addShutdownHook(hook);
                try { run.serve(config); }
                catch (Exception | LinkageError failure) {
                    run.reportFailure(failure);
                    throw failure;
                } finally {
                    try { Runtime.getRuntime().removeShutdownHook(hook); }
                    catch (IllegalStateException shuttingDown) { }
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
        if (args.length == 4 && args[0].equals("catalogue") && args[1].equals("migrate") && args[2].equals("--config")) {
            var config = RelayConfiguration.load(Path.of(args[3]));
            new CatalogueStore(config.catalogueRoot()).migrateLegacy();
            return;
        }
        if (args.length >= 4 && args[0].equals("catalogue") && args[1].equals("retention") && args[2].equals("--config")) {
            retainCatalogue(args);
            return;
        }
        throw new IllegalArgumentException(
            "Usage: serve --config <file> | catalogue import --release-dir <directory> --config <file> | catalogue migrate --config <file> | "
                + RETENTION_USAGE);
    }

    private static void retainCatalogue(String[] args) throws IOException {
        var rollback = new HashSet<String>();
        boolean apply = false;
        boolean online = false;
        for (int i = 4; i < args.length; i++) {
            if (args[i].equals("--apply") && !apply) apply = true;
            else if (args[i].equals("--online") && !online) online = true;
            else if (args[i].equals("--retain") && i + 1 < args.length) rollback.add(PackagePaths.requireHash(args[++i]));
            else throw new IllegalArgumentException("Usage: " + RETENTION_USAGE);
        }
        var config = RelayConfiguration.load(Path.of(args[3]));
        var report = new CatalogueStore(config.catalogueRoot()).collectRetiredGenerations(rollback, apply, online);
        System.out.println(StrictJson.GSON.toJson(report));
        if (report.failure() != null) {
            throw new IOException("Catalogue retention stopped at " + report.failure().identity() + ": " + report.failure().reason());
        }
    }
}
