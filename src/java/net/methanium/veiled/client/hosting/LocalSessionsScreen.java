package net.methanium.veiled.client.hosting;

import java.util.*;
import net.methanium.veiled.hosting.lan.LocalSession;
import net.methanium.veiled.hosting.protocol.SessionKey;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class LocalSessionsScreen extends Screen {
    private final Screen parent;
    private final LocalSessionDiscovery discovery;
    private final Map<SessionKey, LocalSession> sessions = new LinkedHashMap<>();
    private final Map<SessionKey, Button> rows = new HashMap<>();
    private SessionKey selected;
    private Button join;
    private Button address;
    private java.net.InetSocketAddress endpoint;
    private int page;

    public LocalSessionsScreen(Screen parent, LocalSessionDiscovery discovery) {
        super(Component.translatable("hosting.veiled.local_games"));
        this.parent = parent;
        this.discovery = discovery;
    }

    private boolean available(SessionKey key) {
        return discovery.sessions().stream().anyMatch(session -> session.descriptor().key().equals(key)
            && System.nanoTime() - session.receivedAt() < 6_000_000_000L);
    }

    @Override protected void init() {
        discovery.start();
        rows.clear();
        discovery.sessions().forEach(session -> sessions.put(session.descriptor().key(), session));
        var entries = new ArrayList<>(sessions.entrySet());
        int count = Math.max(1, (height - 140) / 24);
        page = Math.min(page, Math.max(0, (entries.size() - 1) / count));
        int start = page * count, x = Math.max(8, width / 2 - 170), w = Math.min(340, width - 16);
        for (int i = start; i < Math.min(entries.size(), start + count); i++) {
            var key = entries.get(i).getKey();
            rows.put(key, addRenderableWidget(Button.builder(Component.empty(), ignored -> {
                selected = key;
                endpoint = null;
                update();
            }).bounds(x, 36 + (i - start) * 24, w, 20).build()));
        }
        addRenderableWidget(Button.builder(Component.literal("<"), ignored -> { page--; rebuildWidgets(); })
            .bounds(x, height - 96, 30, 20).build()).active = page > 0;
        addRenderableWidget(Button.builder(Component.literal(">"), ignored -> { page++; rebuildWidgets(); })
            .bounds(x + w - 30, height - 96, 30, 20).build()).active = start + count < entries.size();
        join = addRenderableWidget(Button.builder(Component.translatable("menu.veiled.join_local"), ignored -> join())
            .bounds(x + 34, height - 96, w - 68, 20).build());
        address = addRenderableWidget(Button.builder(Component.empty(), ignored -> {
            var endpoints = sessions.get(selected).endpoints();
            endpoint = endpoints.get((endpoints.indexOf(endpoint) + 1) % endpoints.size());
            update();
        }).bounds(x, height - 72, w, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.refresh"), ignored -> discovery.refresh())
            .bounds(x, height - 48, (w - 4) / 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), ignored -> onClose())
            .bounds(x + (w + 4) / 2, height - 48, (w - 4) / 2, 20).build());
        update();
    }

    private void update() {
        rows.forEach((key, button) -> {
            var session = sessions.get(key);
            var label = Component.literal((key.equals(selected) ? "> " : "") + session.descriptor().hostDisplayName()
                + " / " + session.descriptor().mapDisplayName() + " / ")
                .append(Component.translatable(available(key) ? "hosting.veiled.available" : "hosting.veiled.no_longer_available"));
            button.setMessage(label);
            button.setTooltip(Tooltip.create(label.copy().append("\n" + String.join("\n",
                session.endpoints().stream().map(Object::toString).toList()))));
        });
        join.active = selected != null && available(selected) && !PrivateHosting.busy() && minecraft.allowsMultiplayer();
        var session = sessions.get(selected);
        if (session != null && !session.endpoints().contains(endpoint)) endpoint = session.endpoints().getFirst();
        address.visible = session != null;
        address.active = session != null && session.endpoints().size() > 1;
        if (session != null) {
            address.setMessage(Component.translatable("hosting.veiled.address", endpoint.toString()));
            address.setTooltip(Tooltip.create(Component.literal(String.join("\n", session.endpoints().stream().map(Object::toString).toList()))));
        }
    }

    private void join() {
        if (!join.active) return;
        var session = sessions.get(selected);
        var key = selected;
        var target = endpoint;
        PrivateHosting.join(this, null, session.descriptor(), target,
            () -> minecraft.gui.screen() == this && available(key)
                && discovery.sessions().stream().anyMatch(value -> value.descriptor().key().equals(key) && value.endpoints().contains(target)));
    }

    @Override public void tick() {
        int before = sessions.size();
        discovery.sessions().forEach(session -> sessions.put(session.descriptor().key(), session));
        if (before != sessions.size()) rebuildWidgets(); else update();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 10, 0xFFFFFFFF);
        if (discovery.sessions().isEmpty()) graphics.centeredText(font,
            Component.translatable("hosting.veiled.searching"), width / 2, 24, 0xFFE4D7BA);
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }
}
