package net.methanium.veiled.server;

import java.util.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.client.*;
import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.map.*;
import net.methanium.veiled.map.cartography.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.*;
import net.minecraft.network.chat.Component;

@SuppressWarnings("UnstableApiUsage")
public final class CartographyClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            context.waitFor(client -> client.player != null && client.gui.screen() == null);
            UUID self = context.computeOnClient(client -> client.player.getUUID());
            int originalGuiScale = context.computeOnClient(client -> client.options.guiScale().get());
            var match = new ObserverTestMatch[1];
            var originalMode = new net.minecraft.world.level.GameType[1];
            try {
                world.runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(self);
                    originalMode[0] = player.gameMode.getGameModeForPlayer();
                    var spawn = new PositionRegion(player.getX(), player.getY(), player.getZ(), 0, 0, 1);
                    match[0] = new ObserverTestMatch(ServerRuntime.get(server), player.level(), spawn, List.of(self));
                    match[0].session.views().resynchronize(self);
                });
                context.waitFor(client -> ClientGameState.inGame()); context.waitTicks(5);
                context.runOnClient(client -> {
                    pressG(client); if (client.gui.screen() != null) throw new AssertionError("G opened a map without cartography");
                });
                world.runOnServer(server -> { match[0].session.views().sessionEnded(self); match[0].close(); match[0] = null; });
                context.waitFor(client -> !ClientGameState.inGame());
                world.runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(self);
                    var spawn = new PositionRegion(player.getX(), player.getY(), player.getZ(), 0, 0, 1);
                    var page = new MapPage("village", "Village", 512, 512, new MapProjection(spawn.x(), spawn.z(), 256, 256, 1, 1),
                        new MapDrawing(PixelLayer.empty().paint(PixelPainting.rectangle(100, 100, 200, 200, 0xFF493426, false), 512, 512), List.of()), List.of(), List.of());
                    var book = new CartographyDefinition("village", false, CartographyDefinition.PageFallback.LAST_OPENED, List.of(page));
                    match[0] = new ObserverTestMatch(ServerRuntime.get(server), player.level(), spawn, List.of(self), null, book);
                    match[0].session.views().resynchronize(self);
                });
                context.waitFor(client -> ClientGameState.inGame() && ClientCartographyState.availableFor(ClientGameState.view().matchId(), client.level.dimension().identifier().toString()));
                context.runOnClient(client -> {
                    pressG(client); if (!(client.gui.screen() instanceof MapViewerScreen)) throw new AssertionError("G did not open the map viewer");
                    if (client.gui.screen() instanceof VeiledScreenInputPolicy policy && policy.allowMovement()
                            || client.gui.screen().isPauseScreen()) throw new AssertionError("Map input policy differs");
                    client.gui.screen().mouseScrolled(120, 120, 0, 2);
                });
                context.waitTick(); context.takeScreenshot("cartography-viewer");
                world.runOnServer(server -> ServerRuntime.get(server).resynchronize(self));
                context.waitFor(client -> ClientCartographyState.state() == ClientCartographyState.CartographyState.READY);
                world.runOnServer(server -> { match[0].session.views().sessionEnded(self); match[0].close(); match[0] = null; });
                context.waitFor(client -> ClientCartographyState.book() == null && !(client.gui.screen() instanceof MapViewerScreen));
                context.runOnClient(client -> {
                    var other = new net.minecraft.client.gui.screens.PauseScreen(true); client.gui.setScreen(other); pressG(client);
                    if (client.gui.screen() != other) throw new AssertionError("G replaced an unrelated GUI"); client.gui.setScreen(null);
                });
                world.runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(self);
                    server.getPlayerList().op(new net.minecraft.server.players.NameAndId(player.getGameProfile()),
                        Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), Optional.empty());
                    ServerRuntime.get(server).createMapEditor(player, "cartography_ui_" + UUID.randomUUID().toString().replace("-", ""), 3);
                });
                context.waitFor(client -> ClientMapEditorState.view() != null && client.gui.screen() == null
                    && client.level.dimension().identifier().toString().equals(ClientMapEditorState.view().levelId()));
                context.runOnClient(client -> {
                    pressG(client); if (!(client.gui.screen() instanceof MapCanvasEditorScreen)) throw new AssertionError("G did not open map creation");
                    if (MapEditorTools.teleportBound()) throw new AssertionError("Default editor teleport is still bound");
                    click(client.gui.screen(), "screen.veiled.cartography.create");
                });
                try {
                    context.waitFor(client -> ClientMapEditorState.cartographyReady());
                } catch (AssertionError failure) {
                    context.runOnClient(client -> {
                        var view = ClientMapEditorState.view();
                        net.methanium.veiled.Veiled.LOGGER.error("Cartography synchronization timed out: revision={}, summary={}, documentPresent={}, error={}",
                            view == null ? -1 : view.draftRevision(), view == null ? null : view.cartography(),
                            ClientMapEditorState.cartography() != null, net.methanium.veiled.client.hud.ClientUiState.lastError());
                    });
                    throw failure;
                }
                context.runOnClient(client -> {
                    try { checkSnapshotBeforeFirstTick(client); }
                    catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                });
                context.waitTick();
                context.runOnClient(client -> {
                    var screen = client.gui.screen();
                    var bounds = CartographyWorkspaceLayout.calculate(screen.width, screen.height, false, true).canvas();
                    var transform = MapCanvasTransform.fit(512, 512, bounds.left() + 8, bounds.top() + 8, bounds.width() - 16, bounds.height() - 16);
                    double cx = (bounds.left() + bounds.right()) / 2.0, cy = (bounds.top() + bounds.bottom()) / 2.0;
                    screen.mouseScrolled(cx, cy, 0, 2); transform = transform.zoom(cx, cy, Math.pow(1.15, 2));
                    var pan = mouse(cx, cy, InputConstants.MOUSE_BUTTON_MIDDLE); screen.mouseClicked(pan, false);
                    screen.mouseDragged(mouse(cx + 8, cy + 4, InputConstants.MOUSE_BUTTON_MIDDLE), 8, 4);
                    screen.mouseReleased(mouse(cx + 8, cy + 4, InputConstants.MOUSE_BUTTON_MIDDLE)); transform = transform.pan(8, 4);
                    var a = transform.toScreen(new MapPoint(220.5, 220.5)); var b = transform.toScreen(new MapPoint(280.5, 280.5));
                    screen.mouseClicked(mouse(a.x(), a.y(), InputConstants.MOUSE_BUTTON_LEFT), false);
                    screen.mouseDragged(mouse(b.x(), b.y(), InputConstants.MOUSE_BUTTON_LEFT), b.x() - a.x(), b.y() - a.y());
                    screen.mouseReleased(mouse(b.x(), b.y(), InputConstants.MOUSE_BUTTON_LEFT));
                });
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && !ClientMapEditorState.cartography().pages().getFirst().drawing().pixels().tiles().isEmpty());
                context.runOnClient(client -> {
                    var pixels = ClientMapEditorState.cartography().pages().getFirst().drawing().pixels();
                    var expected = PixelLayer.empty().paint(PixelPainting.line(220, 220, 280, 280, 0xFF493426), 512, 512);
                    if (!pixels.equals(expected)) throw new AssertionError("Painting mouse coordinates differ after zoom and pan");
                });
                context.runOnClient(client -> client.gui.toastManager().clear());
                context.waitTick(); context.takeScreenshot("cartography-editor");
                context.runOnClient(client -> click(client.gui.screen(), "screen.veiled.cartography.pick_color"));
                context.waitTick(); context.takeScreenshot("cartography-color-picker");
                context.runOnClient(client -> {
                    var screen = client.gui.screen();
                    var hex = screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
                    hex.setValue("#493426");
                    click(screen, "screen.veiled.cartography.apply");
                    if (!(client.gui.screen() instanceof MapCanvasEditorScreen)) throw new AssertionError("Color picker did not return to the persistent workspace");
                });
                context.waitFor(client -> !CartographyEditClient.pending());
                context.runOnClient(client -> {
                    click(client.gui.screen(), "screen.veiled.map.pages");
                    click(client.gui.screen(), "screen.veiled.cartography.add_page");
                    field(client.gui.screen(), "page_name").setValue("Tower A, floor 2");
                    click(client.gui.screen(), "screen.veiled.cartography.add_page");
                });
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()
                    && ClientMapEditorState.cartography().pages().size() == 2);
                context.waitTick();
                context.runOnClient(client -> {
                    var screen = client.gui.screen();
                    clickLiteral(screen, "R");
                    var bounds = CartographyWorkspaceLayout.calculate(screen.width, screen.height, false, true).canvas();
                    var transform = MapCanvasTransform.fit(512, 512, bounds.left() + 8, bounds.top() + 8, bounds.width() - 16, bounds.height() - 16);
                    var a = transform.toScreen(new MapPoint(220.5, 220.5)); var b = transform.toScreen(new MapPoint(270.5, 270.5));
                    screen.mouseClicked(mouse(a.x(), a.y(), InputConstants.MOUSE_BUTTON_LEFT), false);
                    screen.mouseDragged(mouse(b.x(), b.y(), InputConstants.MOUSE_BUTTON_LEFT), b.x() - a.x(), b.y() - a.y());
                    screen.mouseReleased(mouse(b.x(), b.y(), InputConstants.MOUSE_BUTTON_LEFT));
                    field(screen, "region_name").setValue("Tower stairs");
                    click(screen, "screen.veiled.cartography.link_target");
                    String base = ClientMapEditorState.cartography().page("base").displayName();
                    var destination = screen.children().stream().filter(child -> child instanceof Button button && button.visible && button.getMessage().getString().contains(base)).map(Button.class::cast).findFirst().orElseThrow();
                    screen.mouseClicked(mouse(destination.getX() + 5, destination.getY() + 10, InputConstants.MOUSE_BUTTON_LEFT), false);
                    var canvas = CartographyWorkspaceLayout.calculate(screen.width, screen.height, false, true).canvas();
                    screen.mouseClicked(mouse((canvas.left() + canvas.right()) / 2.0, (canvas.top() + canvas.bottom()) / 2.0, InputConstants.MOUSE_BUTTON_LEFT), false);
                    if (client.gui.screen() != screen) throw new AssertionError("Link setup replaced the editing workspace");
                });
                context.waitTick(); context.takeScreenshot("cartography-inline-link");
                context.runOnClient(client -> click(client.gui.screen(), "screen.veiled.cartography.apply_link"));
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()
                    && ClientMapEditorState.cartography().pages().stream().allMatch(page -> page.hotspots().size() == 1));
                context.waitTick();
                context.runOnClient(client -> click(client.gui.screen(), "screen.veiled.map_editor.undo"));
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()
                    && ClientMapEditorState.cartography().pages().stream().allMatch(page -> page.hotspots().isEmpty()));
                context.waitTick();
                context.runOnClient(client -> click(client.gui.screen(), "screen.veiled.map_editor.redo"));
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()
                    && ClientMapEditorState.cartography().pages().stream().allMatch(page -> page.hotspots().size() == 1));
                var workspace = context.computeOnClient(client -> client.gui.screen());
                context.runOnClient(client -> {
                    click(client.gui.screen(), "screen.veiled.cartography.world_regions");
                    field(client.gui.screen(), "region_name").setValue("Tower landing");
                    click(client.gui.screen(), "screen.veiled.cartography.capture_first");
                    if (client.gui.screen() != null) throw new AssertionError("First corner did not return to world movement: " + net.methanium.veiled.client.hud.ClientUiState.lastError());
                });
                context.waitTicks(3);
                context.runOnClient(client -> {
                    pressG(client);
                    if (client.gui.screen() != workspace) throw new AssertionError("G did not resume the persistent workspace");
                    click(client.gui.screen(), "screen.veiled.cartography.capture_second");
                });
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()
                    && ClientMapEditorState.cartography().pages().stream().flatMap(page -> page.worldRegions().stream()).anyMatch(region -> region.name().equals("Tower landing")));
                context.runOnClient(client -> clickLiteral(client.gui.screen(), "P"));
                for (int scale : List.of(1, 2)) {
                    context.runOnClient(client -> {
                        client.options.guiScale().set(scale); client.resizeGui(); client.gui.toastManager().clear();
                        var screen = client.gui.screen();
                        var bounds = CartographyWorkspaceLayout.calculate(screen.width, screen.height, false, true).canvas();
                        var transform = MapCanvasTransform.fit(512, 512, bounds.left() + 8, bounds.top() + 8, bounds.width() - 16, bounds.height() - 16);
                        double cx = (bounds.left() + bounds.right()) / 2.0, cy = (bounds.top() + bounds.bottom()) / 2.0;
                        double zoom = Math.log(4.1 / transform.scale()) / Math.log(1.15);
                        screen.mouseScrolled(cx, cy, 0, zoom); transform = transform.zoom(cx, cy, 4.1 / transform.scale());
                        if (scale == 1) {
                            var a = transform.toScreen(new MapPoint(230.5, 248.5)); var b = transform.toScreen(new MapPoint(260.5, 266.5));
                            screen.mouseClicked(mouse(a.x(), a.y(), InputConstants.MOUSE_BUTTON_LEFT), false);
                            screen.mouseDragged(mouse(b.x(), b.y(), InputConstants.MOUSE_BUTTON_LEFT), b.x() - a.x(), b.y() - a.y());
                            screen.mouseReleased(mouse(b.x(), b.y(), InputConstants.MOUSE_BUTTON_LEFT));
                        }
                        for (var child : screen.children()) if (child instanceof net.minecraft.client.gui.components.AbstractWidget widget && widget.visible && widget.getY() >= 82
                                && widget.getY() + widget.getHeight() > screen.height - 26) throw new AssertionError("Side-panel widget overlaps the footer");
                    });
                    context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending());
                    context.waitTick(); context.takeScreenshot("cartography-pixel-workspace-scale-" + scale);
                }
                world.runOnServer(server -> ServerRuntime.get(server).cancelMapEditor(server.getPlayerList().getPlayer(self)));
                context.waitFor(client -> ClientMapEditorState.view() == null);
            } finally {
                world.runOnServer(server -> {
                    if (match[0] != null) match[0].close();
                    var player = server.getPlayerList().getPlayer(self);
                    if (player != null) {
                        if (originalMode[0] != null) player.setGameMode(originalMode[0]);
                        server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(player.getGameProfile()));
                    }
                });
                context.runOnClient(client -> {
                    ClientCartographyState.clear(); ClientGameState.clear();
                    client.options.guiScale().set(originalGuiScale); client.resizeGui();
                });
            }
        }
    }
    private static void pressG(Minecraft client) {
        KeyMapping.click(InputConstants.getKey(new KeyEvent(InputConstants.KEY_G, 0, 0)));
        ClientTickEvents.END_CLIENT_TICK.invoker().onEndTick(client);
    }
    private static void checkSnapshotBeforeFirstTick(Minecraft client) throws ReflectiveOperationException {
        var snapshot = ClientMapEditorState.class.getDeclaredField("cartography");
        snapshot.setAccessible(true);
        var book = snapshot.get(null); var previous = client.gui.screen();
        try {
            snapshot.set(null, null);
            var loading = new MapCanvasEditorScreen();
            client.gui.setScreen(loading);
            // Deliver the document after init, then render without an intervening screen tick.
            snapshot.set(null, book);
            var graphics = new net.minecraft.client.gui.GuiGraphicsExtractor(client,
                new net.minecraft.client.renderer.state.gui.GuiRenderState(), 0, 0);
            loading.extractRenderState(graphics, 0, 0, 0);
        } finally {
            snapshot.set(null, book); client.gui.setScreen(previous);
        }
    }
    private static MouseButtonEvent mouse(double x, double y, int button) { return new MouseButtonEvent(x, y, new MouseButtonInfo(button, 0)); }
    private static void click(Screen screen, String key) {
        clickLiteral(screen, Component.translatable(key).getString());
    }
    private static EditBox field(Screen screen, String key) {
        return screen.children().stream().filter(child -> child instanceof EditBox box && box.getMessage().getString().equals(Component.translatable("screen.veiled.cartography." + key).getString()))
            .map(EditBox.class::cast).findFirst().orElseThrow();
    }
    private static void clickLiteral(Screen screen, String label) {
        for (int attempt = 0; attempt < 40; attempt++) {
            var button = screen.children().stream().filter(child -> child instanceof Button value && value.visible && value.getMessage().getString().equals(label))
                .map(Button.class::cast).findFirst().orElse(null);
            if (button != null) {
                if (!button.active) throw new AssertionError("Control is disabled: " + label);
                screen.mouseClicked(mouse(button.getX() + button.getWidth() / 2.0, button.getY() + 10, InputConstants.MOUSE_BUTTON_LEFT), false); return;
            }
            screen.mouseScrolled(screen.width - 20, screen.height / 2.0, 0, -1);
        }
        throw new AssertionError("Missing visible control: " + label);
    }
}
