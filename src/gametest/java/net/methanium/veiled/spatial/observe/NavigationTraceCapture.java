package net.methanium.veiled.spatial.observe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Pattern;
import net.methanium.veiled.Veiled;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;

/** Captures Veiled navigation debug traces, such as restart and fallback decisions, without sending them to the console. */
final class NavigationTraceCapture implements AutoCloseable {
    private static final int LIMIT = 4000;
    private static final Pattern ROUTE = Pattern.compile("^DEBUG Navigation request=(\\d+) .* generation=(\\d+) stage=(selected|accepted) outcome=(.*)$");
    private final List<String> lines = new ArrayList<>();
    private final LoggerContext context = (LoggerContext) LogManager.getContext(false);
    private final AbstractAppender appender;
    private final LoggerConfig previous;
    private final boolean created;

    NavigationTraceCapture() {
        appender = new AbstractAppender("veiled-navigation-observe", null, null, true, Property.EMPTY_ARRAY) {
            @Override public void append(LogEvent event) {
                var message = event.getMessage().getFormattedMessage();
                if (!message.contains("avigation")) return;
                synchronized (lines) {
                    if (lines.size() < LIMIT) lines.add(event.getLevel() + " " + message);
                }
            }
        };
        appender.start();
        var configuration = context.getConfiguration();
        previous = configuration.getLoggerConfig(Veiled.MOD_ID);
        created = !previous.getName().equals(Veiled.MOD_ID);
        var logger = new LoggerConfig(Veiled.MOD_ID, Level.DEBUG, false);
        for (var existing : previous.getAppenders().values()) logger.addAppender(existing, previous.getLevel(), null);
        logger.addAppender(appender, Level.DEBUG, null);
        if (!created) configuration.removeLogger(Veiled.MOD_ID);
        configuration.addLogger(Veiled.MOD_ID, logger);
        context.updateLoggers();
    }

    List<String> drain() {
        synchronized (lines) {
            var copy = List.copyOf(lines);
            lines.clear();
            return copy;
        }
    }

    // Completed routes can outlive their producer, so recover its backend from the request that accepted the generation.
    static void resolveBackends(List<NavigationObservation.Route> routes, List<String> traces) {
        var selected = new HashMap<String, String>();
        var accepted = new HashMap<Long, String>();
        for (var trace : traces) {
            var event = ROUTE.matcher(trace);
            if (!event.matches()) continue;
            var request = event.group(1);
            if ("selected".equals(event.group(3))) {
                var backend = event.group(4);
                if (backend.equals("authored") || backend.startsWith("physical"))
                    selected.put(request, backend.equals("authored") ? "authored" : "physical");
            } else if (selected.containsKey(request)) {
                accepted.put(Long.parseLong(event.group(2)), selected.get(request));
            }
        }
        for (var route : routes) {
            var backend = accepted.get(route.generation);
            if (backend != null && route.attachment.startsWith("unknown/"))
                route.attachment = backend + route.attachment.substring("unknown".length());
        }
    }

    @Override public void close() {
        var configuration = context.getConfiguration();
        configuration.removeLogger(Veiled.MOD_ID);
        if (!created) configuration.addLogger(Veiled.MOD_ID, previous);
        context.updateLoggers();
        appender.stop();
    }
}
