package net.methanium.veiled.telemetry;

import io.sentry.*;
import io.sentry.protocol.*;
import java.util.*;

final class SentryRecordProjector {
    private final Scopes scopes;
    private final TelemetryPolicy policy;
    private final String processId, launchRunId;

    SentryRecordProjector(Scopes scopes, TelemetryPolicy policy, String processId, String launchRunId) {
        this.scopes = scopes;
        this.policy = policy;
        this.processId = processId;
        this.launchRunId = launchRunId;
    }

    static DeliveryPriority fallbackPriority(SentryEnvelope envelope, ISerializer serializer) {
        for (var item : envelope.getItems()) {
            if (item.getHeader().getType() != SentryItemType.Event) continue;
            try {
                var event = item.getEvent(serializer);
                if (event != null && "CLIENT_CRASH".equals(event.getExtra("failure_point"))) return DeliveryPriority.TERMINAL;
                if (event != null && event.getMessage() != null && "process.profile.summary".equals(event.getMessage().getFormatted())) continue;
            } catch (Exception invalid) { return DeliveryPriority.ERROR; }
            return DeliveryPriority.ERROR;
        }
        return DeliveryPriority.ROUTINE;
    }

    void capture(TelemetryRecord record, TelemetryRuntime.PersistenceReceipt receipt, RollingProfile.Summary profileEvidence) {
        if (record instanceof TelemetryOperation operation) {
            var transaction = SentryTraceProjection.transaction(operation);
            projectContext(record, transaction);
            transaction.setTag("veiled.outcome", operation.outcome().name().toLowerCase(Locale.ROOT));
            scopes.captureTransaction(transaction, null, new Hint(), null);
            return;
        }
        if (record instanceof TelemetryObservation observation) {
            var attributes = new HashMap<String, Object>(observation.context());
            attributes.putAll(observation.numbers().attributes());
            attributes.put("process_id", processId); attributes.put("release", policy.release()); attributes.put("environment", policy.environment());
            if (!launchRunId.isEmpty()) attributes.put("launch_run_id", launchRunId);
            var parameters = io.sentry.logger.SentryLogParameters.create(new SentryLongDate(Math.multiplyExact(observation.unixMillis(), 1_000_000L)),
                SentryAttributes.fromMap(attributes));
            scopes.logger().log(SentryLogLevel.INFO, parameters, observation.category());
            if (observation.category().equals("client.frame.window")) {
                var values = observation.context();
                var metricParameters = io.sentry.metrics.SentryMetricsParameters.create(Map.of("workload", values.getOrDefault("workload", "OTHER")));
                double count = integer(observation, "active_frames");
                scopes.metrics().count("veiled.client.frames", count, null, metricParameters);
                if (count > 0) {
                    scopes.metrics().gauge("veiled.client.frame.window_mean_ms", integer(observation, "window_mean_nanos") / 1_000_000.0, "millisecond", metricParameters);
                    scopes.metrics().gauge("veiled.client.frame.window_max_ms", integer(observation, "window_max_nanos") / 1_000_000.0, "millisecond", metricParameters);
                }
            }
            return;
        }
        var incident = (TelemetryIncident) record;
        var event = new SentryEvent(new Date(incident.unixMillis()));
        event.setEventId(new SentryId(incident.id())); event.setRelease(policy.release());
        event.setEnvironment(policy.environment()); event.setPlatform("java");
        event.setLevel(switch (incident.level()) { case INFO -> SentryLevel.INFO; case WARNING -> SentryLevel.WARNING; case ERROR -> SentryLevel.ERROR; });
        var message = new Message(); message.setFormatted(incident.category()); event.setMessage(message);
        projectContext(incident, event);
        event.setTag("veiled.kind", kind(incident.kind()));
        event.setTag("veiled.capture_origin", incident.origin().name().toLowerCase(Locale.ROOT));
        SentryTraceProjection.attach(event, incident.trace());
        event.setFingerprints(!incident.grouping().isEmpty() ? incident.grouping()
            : incident.failures().isEmpty() ? List.of(incident.category()) : List.of(incident.category(), "{{ default }}"));
        var exceptions = new ArrayList<SentryException>();
        for (var failure : incident.failures()) {
            var exception = new SentryException(); exception.setType(failure.type());
            var frames = new ArrayList<SentryStackFrame>();
            for (var frame : failure.frames()) {
                var f = new SentryStackFrame(); f.setModule(frame.className()); f.setFunction(frame.method());
                f.setFilename(frame.fileName()); f.setLineno(frame.line()); frames.add(f);
            }
            exception.setStacktrace(new SentryStackTrace(frames)); exceptions.add(exception);
        }
        if (!exceptions.isEmpty()) {
            if (incident.origin() == CaptureOrigin.TERMINAL_CLIENT_CRASH) {
                var mechanism = new Mechanism();
                mechanism.setType("veiled.minecraft.crash_report");
                mechanism.setHandled(false);
                exceptions.getLast().setMechanism(mechanism);
            }
            event.setExceptions(exceptions);
        }
        var hint = new Hint();
        io.sentry.util.HintUtils.setTypeCheckHint(hint, new ExportHint(incident.priority(), receipt));
        byte[] attachment = incident.attachment();
        if (attachment != null) hint.addAttachment(new Attachment(attachment, "veiled-report.json", "application/json"));
        if (profileEvidence != null && incident.priority() != DeliveryPriority.ROUTINE && profileEvidence.overlaps(incident.unixMillis())) {
            byte[] evidence = profileEvidence.evidence();
            if (evidence != null && evidence.length <= policy.limits().itemBytes() / 4
                    && (attachment == null || attachment.length + evidence.length <= policy.limits().itemBytes() / 2))
                hint.addAttachment(new Attachment(evidence, "veiled-profile.json", "application/json"));
        }
        scopes.captureEvent(event, hint);
    }

    private static String kind(IncidentKind kind) {
        return switch (kind) {
            case USER_REPORT -> "manual";
            case CONNECTION_TEST -> "test_upload";
            default -> kind.name().toLowerCase(Locale.ROOT);
        };
    }

    private static long integer(TelemetryRecord incident, String key) {
        var value = incident.numbers().integers().get(key);
        if (value == null) throw new IllegalArgumentException("Missing numeric measurement: " + key);
        return value;
    }
    private void projectContext(TelemetryRecord record, SentryBaseEvent event) {
        var context = new HashMap<String, Object>();
        context.putAll(record.context());
        for (String key : List.of("failure_point", "stage", "runtime_mode", "detector_kind")) {
            String value = record.context().get(key);
            if (value != null) event.setTag("veiled." + key, value);
        }
        String component = record.context().getOrDefault("component",
            record.category().startsWith("client.") ? "client" : record.category().startsWith("server.") ? "game_server"
                : record.category().startsWith("relay.") ? "relay" : "process");
        event.setTag("veiled.component", component);
        String backend = record.context().getOrDefault("graphics_backend", "").toLowerCase(Locale.ROOT);
        if (Set.of("opengl", "vulkan").contains(backend)) event.setTag("veiled.graphics_backend", backend);
        context.put("process_id", processId);
        if (!launchRunId.isEmpty()) context.put("launch_run_id", launchRunId);
        event.getContexts().put("veiled", context);
        if (!record.numbers().attributes().isEmpty())
            event.getContexts().put("veiled_measurements", record.numbers().attributes());
    }

}
