package net.methanium.veiled.client.onboarding;

import java.util.EnumMap;
import java.util.List;
import java.util.function.BiPredicate;
import net.methanium.veiled.client.onboarding.model.OnboardingScope;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class OnboardingAnchors {
    enum Purpose { READ_ONLY_NAVIGATION, INFORMATION, GAMEPLAY_CONTROL }
    enum Id {
        ROLE_LINK(Purpose.READ_ONLY_NAVIGATION, "onboarding.veiled.title.role.read"),
        SELECTOR(Purpose.READ_ONLY_NAVIGATION, "gui.veiled.actions_header"),
        SEATS(Purpose.INFORMATION, "onboarding.veiled.title.inventory.seats"),
        SELF_SEAT(Purpose.GAMEPLAY_CONTROL, "key.veiled.toggle_hand"),
        BOOK(Purpose.READ_ONLY_NAVIGATION, "key.veiled.open_book_and_letter"),
        TARGET(Purpose.GAMEPLAY_CONTROL, "gui.veiled.actions_header"),
        ACTIONS(Purpose.GAMEPLAY_CONTROL, "gui.veiled.actions_header");

        final Purpose purpose;
        final String label;

        Id(Purpose purpose, String label) {
            this.purpose = purpose;
            this.label = label;
        }
    }

    record Lease(Id id, OnboardingScope.Participant scope, Screen screen, long generation, long resources, long seen,
            List<UiRect> bounds, Component name, AbstractWidget widget, BiPredicate<Double, Double> hit) {
        boolean contains(double x, double y) {
            return bounds.stream().anyMatch(rect -> rect.contains(x, y)) && (hit == null || hit.test(x, y));
        }
    }

    private final OnboardingRuntime runtime;
    private final EnumMap<Id, Lease> leases = new EnumMap<>(Id.class);
    private long generation;
    long captionTick;

    OnboardingAnchors(OnboardingRuntime runtime) { this.runtime = runtime; }

    void put(Id id, Screen screen, UiRect bounds) {
        put(id, screen, bounds == null ? List.of() : List.of(bounds), null, null);
    }

    void put(Id id, Screen screen, List<UiRect> bounds, AbstractWidget widget, BiPredicate<Double, Double> hit) {
        var scope = runtime.participant.scope();
        if (scope == null || !runtime.exposures.currentParticipant() || bounds.size() > 16) return;
        int width = screen == null ? Minecraft.getInstance().getWindow().getGuiScaledWidth() : screen.width;
        int height = screen == null ? Minecraft.getInstance().getWindow().getGuiScaledHeight() : screen.height;
        var visible = bounds.stream().map(rect -> new UiRect(Math.max(0, rect.left()), Math.max(0, rect.top()),
            Math.min(width, rect.right()), Math.min(height, rect.bottom()))).filter(rect -> rect.width() > 0 && rect.height() > 0).toList();
        if (visible.isEmpty()) {
            leases.remove(id);
            return;
        }
        leases.put(id, new Lease(id, scope, screen, generation, OnboardingTracks.generation(), runtime.exposures.tickCount,
            visible, widget == null ? Component.translatable(id.label) : widget.getMessage(), widget, hit));
    }

    Lease current(Id id, Screen screen) {
        if (screen != Minecraft.getInstance().gui.screen() || !runtime.token.equals(ClientRoomSession.token())
                || !runtime.exposures.currentParticipant()) return null;
        var lease = leases.get(id);
        if (lease == null || lease.screen() != screen || lease.generation() != generation
                || lease.resources() != OnboardingTracks.generation()
                || !lease.scope().equals(runtime.participant.scope()) || runtime.exposures.tickCount - lease.seen() > 2) return null;
        var widget = lease.widget();
        return widget == null || widget.active && widget.visible && screen != null && containsWidget(screen, widget)
            ? lease : null;
    }

    private static boolean containsWidget(net.minecraft.client.gui.components.events.ContainerEventHandler container, AbstractWidget target) {
        return container.children().stream().anyMatch(child -> child == target
            || child instanceof net.minecraft.client.gui.components.events.ContainerEventHandler nested && containsWidget(nested, target));
    }

    List<UiRect> bounds(Id id, Screen screen) {
        var lease = current(id, screen);
        return lease == null ? List.of() : lease.bounds();
    }

    void beginFrame() { leases.clear(); }

    void remove(Id id) { leases.remove(id); }

    void invalidate() {
        generation++;
        leases.clear();
        captionTick = 0;
    }
}
