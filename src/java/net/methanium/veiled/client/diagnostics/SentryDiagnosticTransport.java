package net.methanium.veiled.client.diagnostics;

import io.sentry.Attachment;
import io.sentry.Hint;
import io.sentry.SentryClient;
import io.sentry.SentryEvent;
import io.sentry.SentryLevel;
import io.sentry.SentryOptions;
import io.sentry.protocol.Message;
import io.sentry.protocol.SentryException;
import io.sentry.protocol.SentryId;
import io.sentry.protocol.SentryStackFrame;
import io.sentry.protocol.SentryStackTrace;
import net.methanium.veiled.debug.client.DiagnosticJson;
import net.methanium.veiled.debug.client.DiagnosticReport;
import net.methanium.veiled.debug.client.SanitizedFailure;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * An owned Sentry client for detached, sanitized reports. Does not initialize
 * the global Sentry capture API, install integrations, or replay reports from disk.
 * Call construction, send, flush, and close on the diagnostic worker.
 *
 * <p>The ingest endpoint still sees the connection's IP address. Configure the
 * Sentry project's IP-address scrubbing in addition to the SDK privacy options.
 */
public final class SentryDiagnosticTransport implements AutoCloseable {
    private static final int MAX_QUEUED_REPORTS = 4;
    private static final int CONNECTION_TIMEOUT_MILLIS = 2_000;
    private static final int READ_TIMEOUT_MILLIS = 2_000;
    private static final int CLOSE_TIMEOUT_MILLIS = 500;
    private static final int CRASH_FLUSH_TIMEOUT_MILLIS = 500;
    private static final Set<String> TAG_CONTEXT_KEYS = Set.of(
        "gpu_vendor", "gpu_name", "gpu_driver", "build", "graphics_backend", "os", "arch", "java", "minecraft",
        "loader", "phase", "screen", "sprinting", "moving", "focused", "vsync",
        "transparency", "workload", "navigation_reason", "room_surface", "panorama_state", "map_operation_stage",
        "voice_state", "launch_mode", "selection_matches", "voice_activation_mode");

    private final BooleanSupplier stillAuthorized;
    private final AtomicBoolean revoked = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final SentryClient client;
    private final String release;
    private final String environment;

    /** The supplied permission must include the caller's captured generation. */
    @SuppressWarnings("deprecation") // Keep the pinned SDK's legacy privacy flag false as well.
    public SentryDiagnosticTransport(String dsn, String release, String environment,
                                     BooleanSupplier stillAuthorized) {
        this.stillAuthorized = Objects.requireNonNull(stillAuthorized);
        this.release = Objects.requireNonNull(release);
        this.environment = Objects.requireNonNull(environment);
        if (!authorized()) throw new IllegalStateException("Remote diagnostics is not authorized");
        if (dsn == null || dsn.isBlank())
            throw new IllegalArgumentException("A diagnostics endpoint must be configured");

        SentryOptions options = new SentryOptions();
        options.setDsn(dsn);
        options.getIntegrations().clear();
        options.getEventProcessors().clear();
        options.setEnableUncaughtExceptionHandler(false);
        options.setEnableShutdownHook(false);
        options.setEnableExternalConfiguration(false);
        options.setEnableAutoSessionTracking(false);
        options.setSendDefaultPii(false);
        options.getDataCollection().setUserInfo(false);
        options.getDataCollection().setFilePaths(false);
        options.setAttachStacktrace(false);
        options.setAttachThreads(false);
        options.setAttachServerName(false);
        options.setSendModules(false);
        options.setSendClientReports(false);
        options.setLogger(null);
        options.getLogs().setEnabled(false);
        options.getMetrics().setEnabled(false);
        options.setCacheDirPath(null);
        options.setEnvelopeDiskCache(null);
        // SdkVersion normally consults a process-wide package/integration registry.
        options.setSdkVersion(null);
        options.setMaxQueueSize(MAX_QUEUED_REPORTS);
        options.setMaxAttachmentSize(DiagnosticJson.MAX_BYTES);
        options.setConnectionTimeoutMillis(CONNECTION_TIMEOUT_MILLIS);
        options.setReadTimeoutMillis(READ_TIMEOUT_MILLIS);
        options.setShutdownTimeoutMillis(CLOSE_TIMEOUT_MILLIS);
        options.setFlushTimeoutMillis(CLOSE_TIMEOUT_MILLIS);
        options.setBeforeSend((event, hint) -> authorized() ? event : null);
        options.setTransportGate(this::authorized);
        client = new SentryClient(options);
        // Permission can change while the SDK constructs its transport.
        if (!authorized()) close();
    }

    /**
     * Enqueues an event, not a delivery confirmation. The bytes must come from
     * DiagnosticJson.encode(report); only this event receives its attachment.
     * The SDK owns a separate bounded sender after this worker returns.
     */
    public void send(DiagnosticReport report, byte[] json) {
        if (!authorized()) return;
        Objects.requireNonNull(report);
        Objects.requireNonNull(json);
        if (json.length == 0 || json.length > DiagnosticJson.MAX_BYTES)
            throw new IllegalArgumentException("Diagnostic attachment has an invalid size");

        SentryEvent event = event(report);
        Hint hint = new Hint();
        // The caller may reuse its array while the SDK serializes asynchronously.
        hint.addAttachment(new Attachment(json.clone(), "veiled-client-report.json", "application/json"));
        if (authorized()) client.captureEvent(event, null, hint);
    }

    /** Best effort, bounded wait for the fatal-crash path only. Never call per frame. */
    public void flushForCrash() {
        if (authorized()) client.flush(CRASH_FLUSH_TIMEOUT_MILLIS);
    }

    /**
     * Revoke before SDK close, which otherwise flushes pending reports.
     * A network request which already started cannot be recalled.
     */
    @Override
    public void close() {
        revoked.set(true);
        if (closed.compareAndSet(false, true)) client.close(false);
    }

    private boolean authorized() {
        if (revoked.get()) return false;
        boolean allowed;
        try {
            allowed = stillAuthorized.getAsBoolean();
        } catch (RuntimeException permissionFailure) {
            allowed = false;
        }
        // A revoked instance is never reused when the setting becomes true again.
        if (!allowed) revoked.set(true);
        return allowed && !revoked.get();
    }

    private SentryEvent event(DiagnosticReport report) {
        SentryEvent event = new SentryEvent(new Date(report.unixMillis()));
        event.setEventId(new SentryId(report.id()));
        event.setLogger("veiled.client");
        event.setPlatform("java");
        event.setRelease(release);
        event.setEnvironment(environment);
        event.setLevel(switch (report.kind()) {
            case ERROR -> SentryLevel.ERROR;
            case FRAME_STALL, ANOMALY -> SentryLevel.WARNING;
            case MANUAL, TEST_UPLOAD -> SentryLevel.INFO;
        });
        Message message = new Message();
        message.setFormatted(switch (report.kind()) {
            case ERROR -> "Veiled client error";
            case FRAME_STALL -> "Veiled client frame stall";
            case ANOMALY -> "Veiled private room invariant";
            case MANUAL -> "Veiled client diagnostic snapshot";
            case TEST_UPLOAD -> "Veiled diagnostics connection test";
        });
        event.setMessage(message);
        event.setFingerprints(List.of("veiled.client", report.fingerprint()));
        event.setTag("veiled.kind", report.kind().name().toLowerCase(Locale.ROOT));
        event.setTag("veiled.schema", Integer.toString(DiagnosticReport.SCHEMA_VERSION));
        if (report.signal() != null) event.setTag("veiled.signal", report.signal().name());
        if (report.failurePoint() != null)
            event.setTag("veiled.failure_point", report.failurePoint().name());
        for (String key : TAG_CONTEXT_KEYS) {
            String value = report.context().get(key);
            if (value != null) event.setTag("veiled." + key, value);
        }
        event.setExtra("veiled.context", report.context());
        event.setExtra("veiled.diagnostic_session", report.diagnosticSession().toString());
        event.setExtra("veiled.frame_interval_nanos", report.frameIntervalNanos());
        event.setExtra("veiled.baseline_nanos", report.baselineNanos());
        if (report.failure() != null) {
            event.setExceptions(exceptions(report.failure()));
            event.setExtra("veiled.stack_truncated", report.failure().truncated());
        }
        return event;
    }

    private static List<SentryException> exceptions(SanitizedFailure failure) {
        List<SentryException> exceptions = new ArrayList<>();
        // Sentry expects root cause first, with each stack oldest frame first.
        for (int i = failure.causes().size() - 1; i >= 0; i--) {
            SanitizedFailure.Cause cause = failure.causes().get(i);
            SentryException exception = new SentryException();
            int separator = cause.type().lastIndexOf('.');
            exception.setType(cause.type().substring(separator + 1));
            if (separator >= 0) exception.setModule(cause.type().substring(0, separator));
            List<SentryStackFrame> frames = new ArrayList<>();
            for (int j = cause.frames().size() - 1; j >= 0; j--) {
                SanitizedFailure.Frame safe = cause.frames().get(j);
                SentryStackFrame frame = new SentryStackFrame();
                frame.setModule(safe.declaringClass());
                frame.setFunction(safe.method());
                if (!safe.sourceFile().isEmpty()) frame.setFilename(safe.sourceFile());
                if (safe.line() > 0) frame.setLineno(safe.line());
                frame.setInApp(safe.declaringClass().startsWith("net.methanium.veiled."));
                frames.add(frame);
            }
            exception.setStacktrace(new SentryStackTrace(frames));
            exceptions.add(exception);
        }
        return exceptions;
    }
}
