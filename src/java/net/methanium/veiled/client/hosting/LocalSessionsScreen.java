package net.methanium.veiled.client.hosting;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class LocalSessionsScreen extends Screen {
    private final Screen parent;
    private final LocalSessionDiscovery discovery;
    private final Map<String, LocalJoinTarget> targets = new LinkedHashMap<>();
    private final Map<String, Button> rows = new LinkedHashMap<>();
    private String selected;
    private java.net.InetSocketAddress endpoint;
    private Button join, address;
    private java.util.List<java.net.InetSocketAddress> addressChoices = java.util.List.of();
    private int page;

    public LocalSessionsScreen(Screen parent, LocalSessionDiscovery discovery) {
        super(Component.translatable("hosting.veiled.local_games")); this.parent = parent; this.discovery = discovery;
    }
    private LocalJoinTarget current(String key) {
        return discovery.targets().stream().filter(target -> target.key().equals(key)).findFirst().orElse(null);
    }
    @Override protected void init() {
        discovery.start(); rows.clear();
        discovery.targets().forEach(target -> targets.put(target.key(), target));
        var entries = new ArrayList<>(targets.entrySet());
        int count = Math.max(1, (height - 140) / 24);
        page = Math.min(page, Math.max(0, (entries.size() - 1) / count));
        int start = page * count, x = Math.max(8, width / 2 - 170), w = Math.min(340, width - 16);
        for (int i = start; i < Math.min(entries.size(), start + count); i++) {
            var key = entries.get(i).getKey();
            rows.put(key, addRenderableWidget(Button.builder(Component.empty(), ignored -> {
                selected = key; endpoint = null; rebuildWidgets();
            }).bounds(x, 36 + (i - start) * 24, w, 20).build()));
        }
        addRenderableWidget(Button.builder(Component.literal("<"), ignored -> { page--; rebuildWidgets(); })
            .bounds(x, height - 96, 30, 20).build()).active = page > 0;
        addRenderableWidget(Button.builder(Component.literal(">"), ignored -> { page++; rebuildWidgets(); })
            .bounds(x + w - 30, height - 96, 30, 20).build()).active = start + count < entries.size();
        join = addRenderableWidget(Button.builder(Component.translatable("menu.veiled.join_local"), ignored -> join())
            .bounds(x + 34, height - 96, w - 68, 20).build());
        var chosen = targets.get(selected);
        addressChoices = chosen == null ? java.util.List.of() : chosen.endpoints();
        if (!addressChoices.isEmpty()) {
            if (endpoint == null || !addressChoices.contains(endpoint)) endpoint = addressChoices.getFirst();
            var control = new net.methanium.veiled.client.screen.widgets.CyclingControl<>(addressChoices, () -> endpoint,
                value -> Component.translatable("hosting.veiled.address", value.toString()), value -> { endpoint = value; update(); },
                new net.methanium.veiled.client.screen.widgets.UiRect(x, height - 72, x + w, height - 52));
            address = addRenderableWidget(control.widget());
        } else address = addRenderableWidget(Button.builder(Component.empty(), ignored -> {})
            .bounds(x, height - 72, w, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.refresh"), ignored -> discovery.refresh())
            .bounds(x, height - 48, (w - 4) / 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), ignored -> onClose())
            .bounds(x + (w + 4) / 2, height - 48, (w - 4) / 2, 20).build());
        update();
    }
    private void update() {
        rows.forEach((key, button) -> {
            var target = targets.get(key);
            var label = Component.literal((key.equals(selected) ? "> " : "") + target.displayName() + " / ")
                .append(Component.translatable(current(key) != null ? "hosting.veiled.available" : "hosting.veiled.no_longer_available"));
            button.setMessage(label);
            button.setTooltip(Tooltip.create(label.copy().append("\n" + String.join("\n", target.endpoints().stream().map(Object::toString).toList()))));
        });
        var current = current(selected);
        join.active = current != null && !PrivateHosting.busy() && minecraft.allowsMultiplayer();
        var target = targets.get(selected);
        if (target != null && !target.endpoints().isEmpty() && (endpoint == null || !target.endpoints().contains(endpoint))) endpoint = target.endpoints().getFirst();
        address.visible = target != null && endpoint != null;
        address.active = target != null && target.endpoints().size() > 1;
        if (address.visible) address.setMessage(Component.translatable("hosting.veiled.address", endpoint.toString()));
    }
    private void join() {
        if (!join.active || endpoint == null) return;
        var selectedKey = selected; var selectedEndpoint = endpoint; var target = current(selectedKey);
        if (target == null || !target.endpoints().contains(selectedEndpoint)) return;
        if (target instanceof LocalJoinTarget.Managed managed) {
            PrivateHosting.join(this, null, managed.session().descriptor(), selectedEndpoint, () -> {
                var latest = current(selectedKey);
                return minecraft.gui.screen() == this && latest instanceof LocalJoinTarget.Managed
                    && latest.endpoints().contains(selectedEndpoint);
            });
        } else if (target instanceof LocalJoinTarget.Dedicated dedicated) {
            net.methanium.veiled.client.VeiledServerConnection.joinEndpoint(this, dedicated.displayName(), selectedEndpoint);
        }
    }
    @Override public void tick() {
        discovery.tick();
        int before = targets.size();
        discovery.targets().forEach(target -> targets.put(target.key(), target));
        while (targets.size() > 128) {
            var oldest = targets.keySet().stream().filter(key -> !key.equals(selected)).findFirst().orElse(null);
            if (oldest == null) break;
            targets.remove(oldest);
        }
        var chosen = targets.get(selected);
        var endpoints = chosen == null ? java.util.List.<java.net.InetSocketAddress>of() : chosen.endpoints();
        if (before != targets.size() || !addressChoices.equals(endpoints)) rebuildWidgets(); else update();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 10, 0xFFFFFFFF);
        String status = discovery.failed() ? "hosting.veiled.local.failed"
            : discovery.partial() ? "hosting.veiled.local.partial"
            : discovery.targets().isEmpty() ? discovery.searching() ? "hosting.veiled.local.searching" : "hosting.veiled.local.empty" : null;
        if (status != null) {
            var message = Component.translatable(status);
            if (discovery.partial() && !discovery.failedInterfaces().isEmpty())
                message.append(" (" + discovery.failedInterfaces() + ")");
            graphics.centeredText(font, message, width / 2, 24, 0xFFE4D7BA);
        }
    }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
}
