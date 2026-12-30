package net.methanium.veiled.spatial.observe;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
 * Hook point for planner state. Each probe samples the client once per observed tick; changed values land in the report
 * timeline. Probes read internals reflectively and tolerate missing members, so planner refactors degrade a probe to
 * {@code null} instead of breaking the harness.
 */
public final class NavigationObserveProbes {
    /** Runs on the client thread. Return JSON-friendly values: strings, numbers, booleans, lists, or maps of those. */
    public interface Probe {
        String name();
        Object sample(Minecraft client);
    }

    private static final List<Probe> probes = new CopyOnWriteArrayList<>(List.of(clientState(), diagnostics()));

    private NavigationObserveProbes() {}

    /** Adds a probe for every later scenario, for example one that reads new per-request planner diagnostics. */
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

    static GuidanceRoute guidance() { return (GuidanceRoute) field(NavigationPathRenderer.class, "spatialGuidance"); }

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

    static Object paged() { return field(ClientNavigationService.class, "paged"); }

    /** The plan still searching, or the plan that produced the accepted route. */
    static Object plan() {
        var paged = paged();
        var pending = field(paged, "pending");
        var plan = field(pending, "plan");
        return plan != null ? plan : field(field(paged, "accepted"), "producer");
    }

    private static Probe clientState() {
        return new Probe() {
            @Override public String name() { return "client"; }
            @Override public Object sample(Minecraft client) {
                var paged = paged();
                var values = new LinkedHashMap<String, Object>();
                values.put("status", String.valueOf(ClientNavigationService.status()));
                if (paged == null) return values;
                values.put("routingPolicy", text(field(paged, "routingPolicy")));
                values.put("preference", text(field(paged, "preference")));
                values.put("terminal", text(field(paged, "terminal")));
                values.put("replanning", field(paged, "replanning"));
                values.put("roadRetryAt", field(paged, "roadRetryAt"));
                var pending = field(paged, "pending");
                values.put("pending", pending != null);
                values.put("pendingPhysical", call(field(pending, "plan"), "physical"));
                var accepted = field(paged, "accepted");
                values.put("accepted", accepted != null);
                values.put("acceptedPhysical", call(field(accepted, "producer"), "physical"));
                values.put("guidedCursor", field(field(field(paged, "presentation"), "guided"), "cursor") != null);
                return values;
            }
        };
    }

    /** Calls any zero-argument method whose name mentions diagnostics on the live navigation objects. */
    private static Probe diagnostics() {
        return new Probe() {
            @Override public String name() { return "diagnostics"; }
            @Override public Object sample(Minecraft client) {
                var values = new LinkedHashMap<String, Object>();
                discover(values, "service", ClientNavigationService.class);
                discover(values, "paged", paged());
                discover(values, "plan", plan());
                discover(values, "surface", NavigationSurfaceRenderer.class);
                return values;
            }
        };
    }

    private static void discover(Map<String, Object> values, String prefix, Object owner) {
        if (owner == null) return;
        boolean statics = owner instanceof Class<?>;
        var type = statics ? (Class<?>) owner : owner.getClass();
        for (Method method : type.getDeclaredMethods()) {
            if (method.getParameterCount() != 0 || method.getReturnType() == void.class
                    || Modifier.isStatic(method.getModifiers()) != statics
                    || !method.getName().toLowerCase(Locale.ROOT).contains("diagnostic")) continue;
            try {
                method.setAccessible(true);
                values.put(prefix + "." + method.getName(), text(method.invoke(statics ? null : owner)));
            } catch (ReflectiveOperationException | RuntimeException failure) {
                values.put(prefix + "." + method.getName(), "unavailable: " + failure);
            }
        }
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
