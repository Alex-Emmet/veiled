package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;

import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.screen.LiveVeiledScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

@SuppressWarnings("UnstableApiUsage")
public final class ClientUiRefreshClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
        context.waitFor(client -> client.player != null);
        context.runOnClient(client -> {
            var previous = client.gui.screen();
            try {
                var first = new Probe();
                var second = new Probe();
                client.gui.setScreen(first);
                ClientUiRefresh.clear();
                ClientUiRefresh.request(client, Set.of(UiDomain.LETTERS));
                ClientUiRefresh.request(client, Set.of(UiDomain.SETUP));
                ClientUiRefresh.flush(client);
                if (first.calls != 1 || !first.domains.equals(Set.of(UiDomain.LETTERS, UiDomain.SETUP)))
                    throw new AssertionError("Refresh domains were not coalesced");

                ClientUiRefresh.request(client, Set.of(UiDomain.CLOCK));
                client.gui.setScreen(second);
                ClientUiRefresh.flush(client);
                if (first.calls != 1 || second.calls != 0) throw new AssertionError("Abandoned screen was refreshed");

                client.gui.setScreen(first);
                ClientUiRefresh.request(client, Set.of(UiDomain.CLOCK));
                client.gui.setScreen(second);
                ClientUiRefresh.request(client, Set.of(UiDomain.REFERENCE));
                ClientUiRefresh.flush(client);
                if (second.calls != 1 || !second.domains.equals(Set.of(UiDomain.REFERENCE)))
                    throw new AssertionError("New screen inherited abandoned domains");

                second.reentrant = true;
                ClientUiRefresh.request(client, Set.of(UiDomain.SETUP));
                ClientUiRefresh.flush(client);
                if (second.calls != 2) throw new AssertionError("Reentrant refresh ran in the same batch");
                ClientUiRefresh.flush(client);
                if (second.calls != 3 || !second.domains.equals(Set.of(UiDomain.ACTIONS)))
                    throw new AssertionError("Reentrant refresh was lost");
                ClientUiRefresh.request(client, Set.of(UiDomain.LETTERS));
                ClientUiRefresh.clear();
                ClientUiRefresh.flush(client);
                if (second.calls != 3) throw new AssertionError("Cleared session refreshed its old screen");

                var replacement = new Probe();
                second.next = replacement;
                ClientUiRefresh.request(client, Set.of(UiDomain.LETTERS));
                client.gui.extractRenderState(net.minecraft.client.DeltaTracker.ZERO, false, true);
                if (client.gui.screen() != replacement || second.extractions != 0 || replacement.extractions != 1)
                    throw new AssertionError("GUI extraction used the screen removed by refresh");
            } finally {
                ClientUiRefresh.clear();
                client.gui.setScreen(previous);
            }
        });
        }
    }

    private static final class Probe extends Screen implements LiveVeiledScreen {
        int calls;
        Set<UiDomain> domains = Set.of();
        boolean reentrant;
        int extractions;
        Screen next;

        Probe() { super(Component.literal("Refresh probe")); }
        @Override public void refreshFromView() {}
        @Override public void refreshFromView(Set<UiDomain> changes) {
            calls++;
            domains = Set.copyOf(changes);
            if (reentrant) {
                reentrant = false;
                ClientUiRefresh.request(minecraft, Set.of(UiDomain.ACTIONS));
            }
            if (next != null) minecraft.gui.setScreen(next);
        }
        @Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int x, int y, float delta) {
            extractions++;
            super.extractRenderState(graphics, x, y, delta);
        }
    }
}
