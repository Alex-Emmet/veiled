package net.methanium.veiled.spatial.observe;

import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import net.methanium.veiled.client.navigation.ClientNavigationService;
import net.methanium.veiled.client.navigation.GuidanceRoute;
import net.methanium.veiled.client.navigation.NavigationPathRenderer;
import net.methanium.veiled.client.navigation.NavigationSurfaceRenderer;
import net.methanium.veiled.infrastructure.navigation.display.DisplayRoute;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * Hook point for navigation state. Each probe samples the client once per observed tick; changed values land in the report
 * timeline. Probes read internals reflectively and tolerate missing members, so refactors degrade a probe to
 * {@code null} instead of breaking the harness.
 */
public final class NavigationObserveProbes {
    /** Runs on the client thread. Return JSON-friendly values: strings, numbers, booleans, lists, or maps of those. */
    public interface Probe {
        String name();
        Object sample(Minecraft client);
    }

    private static final List<Probe> probes = new CopyOnWriteArrayList<>(List.of(clientState(), surface()));

    private NavigationObserveProbes() {}

    /** Adds a probe for every later scenario. */
    public static void register(Probe probe) { probes.add(probe); }

    static Map<String, Object> sample(Minecraft client) {
        var values = new LinkedHashMap<String, Object>();
        for (var probe : probes) {
            try {
                values.put(probe.name(), probe.sample(client));
            } catch (RuntimeException failure) {
                values.put(probe.name(), "probe failed: " + failure);
            }
        }
        return values;
    }

    static GuidanceRoute guidance() { return (GuidanceRoute) field(NavigationPathRenderer.class, "guidance"); }

    /** The finished corner-to-corner route for the current guidance, or null while it is being built. */
    static NavigationRoute displayRoute() {
        return field(field(NavigationPathRenderer.class, "display"), "route") instanceof DisplayRoute display ? display.route() : null;
    }

    /** Where the moving leg starts and where it joins the fixed line, for every change of the guidance line. */
    static GuidanceLineState line() {
        var anchor = field(NavigationSurfaceRenderer.class, "anchor");
        return field(anchor, "line") == null ? null : new GuidanceLineState((Vec3) call(anchor, "start"),
            (double) call(anchor, "aim"), (double) call(anchor, "hidden"));
    }

    record GuidanceLineState(Vec3 start, double aim, double hidden) {}

    private static Probe clientState() {
        return new Probe() {
            @Override public String name() { return "client"; }
            @Override public Object sample(Minecraft client) {
                var route = field(field(ClientNavigationService.class, "guidance"), "route");
                var downloads = field(ClientNavigationService.class, "downloads");
                var values = new LinkedHashMap<String, Object>();
                values.put("status", ClientNavigationService.status().name());
                values.put("route", text(call(route, "status")));
                values.put("revision", call(route, "revision"));
                values.put("blockedSegment", call(route, "blockedSegment"));
                values.put("pieces", call(downloads, "revision"));
                values.put("complete", call(downloads, "complete"));
                values.put("failing", call(downloads, "failing"));
                return values;
            }
        };
    }

    private static Probe surface() {
        return new Probe() {
            @Override public String name() { return "surface"; }
            @Override public Object sample(Minecraft client) { return text(NavigationSurfaceRenderer.diagnostics()); }
        };
    }

    static String text(Object value) { return value == null ? null : String.valueOf(value); }

    static Object field(Object owner, String name) {
        if (owner == null) return null;
        var type = owner instanceof Class<?> value ? value : owner.getClass();
        for (var current = type; current != null; current = current.getSuperclass()) {
            try {
                var field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(Modifier.isStatic(field.getModifiers()) ? null : owner);
            } catch (NoSuchFieldException ignored) {
            } catch (ReflectiveOperationException | RuntimeException failure) {
                return null;
            }
        }
        return null;
    }

    static Object call(Object owner, String name) {
        if (owner == null) return null;
        for (var current = owner.getClass(); current != null; current = current.getSuperclass()) {
            try {
                var method = current.getDeclaredMethod(name);
                method.setAccessible(true);
                return method.invoke(owner);
            } catch (NoSuchMethodException ignored) {
            } catch (ReflectiveOperationException | RuntimeException failure) {
                return null;
            }
        }
        return null;
    }

}
