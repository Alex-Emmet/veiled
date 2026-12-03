package net.methanium.veiled.server;

import static net.methanium.veiled.map.CartographyViewportTestView.*;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.client.screen.cartography.support.CartographyWorkspaceLayout;
import net.methanium.veiled.client.screen.cartography.workspace.MapCanvasEditorScreen;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.cartography.viewer.CartographyPanel;
import net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen;
import net.methanium.veiled.client.screen.cartography.viewer.MapLoadingScreen;
import net.methanium.veiled.client.screen.cartography.viewer.PublishedCartographyScreen;
import net.methanium.veiled.client.screen.cartography.viewer.PublishedCartographyBrowser;
import net.methanium.veiled.client.screen.cartography.editor.MapEditorScreen;

import net.methanium.veiled.client.cartography.*;
import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.session.*;

import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.CartographyViewportTestView;
import net.methanium.veiled.map.LiveCartographyGameTestFixture;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.spatial.SpatialContextId;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.client.*;
import net.methanium.veiled.client.screen.*;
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
            var waitingBook = new CartographyDefinition[1];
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
                    pressG(client); if (!(client.gui.screen() instanceof MapLoadingScreen)) throw new AssertionError("G did not explain unavailable cartography");
                    client.gui.screen().onClose();
                });
                world.runOnServer(server -> { match[0].session.views().sessionEnded(self); match[0].close(); match[0] = null; });
                context.waitFor(client -> !ClientGameState.inGame());
                world.runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(self);
                    var spawn = new PositionRegion(player.getX(), player.getY(), player.getZ(), 0, 0, 1);
                    var page = new MapPage("village", "Village", 512, 512, new MapProjection(spawn.x(), spawn.z(), 256, 256, 1, 1),
                        new MapDrawing(PixelLayer.empty().paint(PixelPainting.rectangle(100, 100, 200, 200, 0xFF493426, true), 512, 512), List.of()), List.of(), List.of());
                    var secondPage = new MapPage("interior", "Interior", 512, 512, page.projection(), new MapDrawing(PixelLayer.empty(), List.of()), List.of(), List.of());
                    var book = new CartographyDefinition("village", true, CartographyDefinition.PageFallback.LAST_OPENED, List.of(page, secondPage));
                    waitingBook[0] = book;
                    var liveBook = LiveCartographyGameTestFixture.reopen(server, spawn, book);
                    match[0] = new ObserverTestMatch(ServerRuntime.get(server), player.level(), spawn, List.of(self), null, liveBook);
                    match[0].session.views().resynchronize(self);
                });
                context.waitFor(client -> ClientGameState.inGame() && ClientSpatialState.context() != null
                    && ClientLiveCartographyState.viewable(client.level.dimension().identifier().toString()));
                context.runOnClient(client -> {
                    if (ClientLiveCartographyState.book().pages().stream().anyMatch(page -> !page.drawing().pixels().tiles().isEmpty())) {
                        throw new AssertionError("The live map root initialized raster data");
                    }
                });
                context.runOnClient(client -> {
                    pressG(client); if (!(client.gui.screen() instanceof MapViewerScreen)) throw new AssertionError("G did not open the map viewer");
                    if (client.gui.screen() instanceof VeiledScreenInputPolicy policy && policy.allowMovement()
                            || client.gui.screen().isPauseScreen()) throw new AssertionError("Map input policy differs");
                });
                context.waitFor(client -> liveRasterVisible(viewerPanel(client.gui.screen())));
                if (Boolean.getBoolean("veiled.captureCartographyViewport")) {
                    context.runOnClient(client -> client.gui.toastManager().clear());
                    context.takeScreenshot("cartography-viewport-fit");
                    context.waitTicks(16);
                }
                context.runOnClient(client -> {
                    client.gui.screen().mouseScrolled(120, 120, 0, 2);
                    try { checkViewerSidebar(client.gui.screen()); }
                    catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                });
                context.waitFor(client -> liveRasterVisible(viewerPanel(client.gui.screen())));
                context.takeScreenshot("cartography-viewer");
                if (Boolean.getBoolean("veiled.captureCartographyViewport")) captureViewportPan(context);
                captureValidation(context, 0, 10);
                context.runOnClient(client -> click(viewerPanel(client.gui.screen()), "screen.veiled.map.pages"));
                context.waitFor(client -> validationBadge(viewerPanel(client.gui.screen()), " !"));
                context.takeScreenshot("cartography-validation");
                context.runOnClient(client -> openInterior(viewerPanel(client.gui.screen())));
                context.waitFor(client -> {
                    var panel = viewerPanel(client.gui.screen());
                    var interior = ClientLiveCartographyState.book().page("interior");
                    return liveRasterComplete(panel) && liveViewport(panel).projected(interior).drawing().elements().stream()
                        .anyMatch(element -> element.id().equals("interior-label"));
                });
                context.runOnClient(client -> client.gui.toastManager().clear());
                context.waitTick();
                context.takeScreenshot("cartography-viewport-large");
                captureValidation(context, 10, 24);
                world.runOnServer(server -> ServerRuntime.get(server).connections().resynchronize(self));
                context.waitFor(client -> ClientCartographyState.state() == ClientCartographyState.CartographyState.READY);
                var archived = new CartographyDefinition[1];
                world.runOnServer(server -> { archived[0] = match[0].world.definition().cartography(); match[0].session.views().sessionEnded(self); match[0].close(); match[0] = null; });
                context.waitFor(client -> ClientCartographyState.book() == null && !(client.gui.screen() instanceof MapViewerScreen));
                var waiting = new WaitingConfig[1];
                var previewIds = new String[2];
                world.runOnServer(server -> {
                    var manager = ServerRuntime.get(server); waiting[0] = manager.configuration().waitingConfig();
                    previewIds[0] = LiveCartographyGameTestFixture.installLegacyPreview(manager, "Waiting preview", waitingBook[0]);
                    previewIds[1] = LiveCartographyGameTestFixture.installLegacyPreview(manager, "Archive preview", archived[0]);
                    manager.configuration.replaceWaitingConfigForTest(new WaitingConfig(previewIds[0], waiting[0].roster(), waiting[0].gameOverrides()));
                });
                context.waitFor(client -> !ClientGameState.inGame() && ClientCartographyState.preview() && ClientCartographyState.state() == ClientCartographyState.CartographyState.READY);
                context.runOnClient(client -> { pressG(client); if (!(client.gui.screen() instanceof PublishedCartographyScreen)) throw new AssertionError("G did not open the published waiting-map browser"); });
                context.waitFor(client -> ClientCartographyCatalogueState.entries().stream().anyMatch(entry ->
                    entry.displayName().equals("Archive preview") && entry.document() != null));
                context.waitTick();
                context.runOnClient(client -> clickLiteral(browser(client.gui.screen()), "Archive preview"));
                context.waitFor(client -> {
                    var panel = browser(client.gui.screen()).children().stream().filter(CartographyPanel.class::isInstance)
                        .map(CartographyPanel.class::cast).findFirst().orElse(null);
                    return panel != null && liveRasterVisible(panel);
                });
                context.takeScreenshot("cartography-lobby-preview");
                context.runOnClient(client -> client.gui.screen().onClose());
                var lobby = SpatialContextId.create();
                world.runOnServer(server -> {
                    var dense = new WaitingConfig(previewIds[1], waiting[0].roster(), waiting[0].gameOverrides());
                    ServerRuntime.get(server).configuration.replaceWaitingConfigForTest(dense);
                    CartographyViewportTestView.attach(server, self, lobby, waitingBook[0]);
                });
                var upcoming = CartographyViewportTestView.open(context, lobby, CartographyClientGameTest::pressG);
                world.runOnServer(server -> {
                    var replacement = new WaitingConfig(previewIds[0], waiting[0].roster(), waiting[0].gameOverrides());
                    ServerRuntime.get(server).configuration.replaceWaitingConfigForTest(replacement);
                });
                CartographyViewportTestView.awaitReplacement(context, lobby, upcoming);
                world.runOnServer(server -> {
                    var manager = ServerRuntime.get(server);
                    manager.spatialContexts().clear(server.getPlayerList().getPlayer(self));
                    manager.spatialContexts().publish(server);
                    manager.configuration.replaceWaitingConfigForTest(waiting[0]);
                    for (String id : previewIds) manager.maps().delete(id, UUID.randomUUID().toString());
                });
                context.waitFor(client -> ClientCartographyState.book() == null && !(client.gui.screen() instanceof MapViewerScreen));
                context.runOnClient(client -> {
                    var other = new net.minecraft.client.gui.screens.PauseScreen(true); client.gui.setScreen(other); pressG(client);
                    if (client.gui.screen() != other) throw new AssertionError("G replaced an unrelated GUI"); client.gui.setScreen(null);
                });
                world.runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(self);
                    server.getPlayerList().op(new net.minecraft.server.players.NameAndId(player.getGameProfile()),
                        Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), Optional.empty());
                    ServerRuntime.get(server).mapOperations().createMapEditor(player, "cartography_ui_" + UUID.randomUUID().toString().replace("-", ""), 3);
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
                context.runOnClient(CartographyClientGameTest::checkEditorReturnDestination);
                context.waitTick();
                context.runOnClient(client -> {
                    var screen = client.gui.screen();
                    var bounds = CartographyWorkspaceLayout.calculate(screen.width, screen.height, false, true).canvas();
                    var transform = MapCanvasTransform.fit(512, 512, bounds.left(), bounds.top(), bounds.width(), bounds.height());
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
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && editorPixel(client, 220, 220) == 0xFF493426);
                world.runOnServer(server -> {
                    var pixels = ServerRuntime.get(server).mapAdmin().status(self).definition().cartography().page("base").drawing().pixels();
                    var expected = PixelLayer.empty().paint(PixelPainting.line(220, 220, 280, 280, 0xFF493426), 512, 512);
                    if (!pixels.equals(expected)) throw new AssertionError("Committed paint differs after zoom and pan");
                });
                context.runOnClient(client -> {
                    if (!ClientMapEditorState.cartography().page("base").drawing().pixels().tiles().isEmpty())
                        throw new AssertionError("Ordinary editor view assembled an authoritative raster");
                });
                // Reconcile the published draft before sending the next gesture.
                context.waitTick();
                long beforeRightPaint = context.computeOnClient(client -> ClientMapEditorState.view().draftRevision());
                context.runOnClient(client -> {
                    var screen = (MapCanvasEditorScreen) client.gui.screen();
                    var position = screenPoint(screen, new MapPoint(300.5, 300.5));
                    screen.mouseClicked(mouse(position.x(), position.y(), InputConstants.MOUSE_BUTTON_RIGHT), false);
                    screen.mouseReleased(mouse(position.x(), position.y(), InputConstants.MOUSE_BUTTON_RIGHT));
                });
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()
                    && ClientMapEditorState.view().draftRevision() > beforeRightPaint);
                world.runOnServer(server -> {
                    var pixels = ServerRuntime.get(server).mapAdmin().status(self).definition().cartography().page("base").drawing().pixels();
                    if (pixels.sample(300, 300) != 0xFF367FA0) throw new AssertionError("Right mouse paint differs");
                });
                long beforeFill = context.computeOnClient(client -> ClientMapEditorState.view().draftRevision());
                context.runOnClient(client -> {
                    var screen = (MapCanvasEditorScreen) client.gui.screen();
                    click(screen, "screen.veiled.cartography.fill");
                    var position = screenPoint(screen, new MapPoint(300.5, 300.5));
                    screen.mouseClicked(mouse(position.x(), position.y(), InputConstants.MOUSE_BUTTON_LEFT), false);
                });
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()
                    && ClientMapEditorState.view().draftRevision() > beforeFill);
                world.runOnServer(server -> {
                    var pixels = ServerRuntime.get(server).mapAdmin().status(self).definition().cartography().page("base").drawing().pixels();
                    if (pixels.sample(300, 300) != 0xFF493426 || pixels.sample(301, 300) != 0)
                        throw new AssertionError("Fill used incomplete raster data");
                });
                context.runOnClient(client -> {
                    var screen = (MapCanvasEditorScreen) client.gui.screen();
                    screen.keyPressed(new KeyEvent(InputConstants.KEY_I, 0, 0));
                    var position = screenPoint(screen, new MapPoint(220.5, 220.5));
                    screen.mouseClicked(mouse(position.x(), position.y(), InputConstants.MOUSE_BUTTON_RIGHT), false);
                });
                context.waitFor(client -> paintColor(client.gui.screen(), "secondary") == 0xFF493426);
                CartographyViewportTestView.checkEditorPreview(context);
                context.runOnClient(client -> {
                    click(client.gui.screen(), "screen.veiled.cartography.calibration_tab");
                    field(client.gui.screen(), "blocks_per_pixel").setValue("3.25");
                });
                long beforePaint = context.computeOnClient(client -> ClientMapEditorState.view().draftRevision());
                world.runOnServer(server -> {
                    var admin = ServerRuntime.get(server).mapAdmin(); var player = server.getPlayerList().getPlayer(self); var status = admin.status(self);
                    admin.applyAction(player, status.sessionId(), status.draftRevision(), new MapEditorAction.PaintMapPixels("base", List.of(new PixelSpan(1, 1, 1, 0xFF2255AA))));
                });
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && ClientMapEditorState.view().draftRevision() > beforePaint); context.waitTick();
                context.runOnClient(client -> {
                    if (!field(client.gui.screen(), "blocks_per_pixel").getValue().equals("3.25")) throw new AssertionError("Unrelated painting discarded the projection draft");
                });
                long beforeProjection = context.computeOnClient(client -> ClientMapEditorState.view().draftRevision());
                world.runOnServer(server -> {
                    var admin = ServerRuntime.get(server).mapAdmin(); var player = server.getPlayerList().getPlayer(self); var status = admin.status(self);
                    var p = status.definition().cartography().page("base").projection();
                    admin.applyAction(player, status.sessionId(), status.draftRevision(), new MapEditorAction.SetPageProjection("base",
                        new MapProjection(p.originX() + 1, p.originZ(), p.offsetX(), p.offsetY(), p.scaleX(), p.scaleY(), p.shearX(), p.shearY())));
                });
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && ClientMapEditorState.view().draftRevision() > beforeProjection); context.waitTick();
                context.runOnClient(client -> {
                    if (!field(client.gui.screen(), "blocks_per_pixel").getValue().equals("3.25")) throw new AssertionError("Conflicting projection discarded local input");
                    click(client.gui.screen(), "screen.veiled.cartography.reload_form");
                    if (field(client.gui.screen(), "blocks_per_pixel").getValue().equals("3.25")) throw new AssertionError("Conflict reload did not restore server values");
                    click(client.gui.screen(), "screen.veiled.cartography.draw");
                });
                context.runOnClient(client -> client.gui.toastManager().clear());
                context.waitTick(); context.takeScreenshot("cartography-editor");
                context.runOnClient(client -> click(client.gui.screen(), "screen.veiled.cartography.primary_color"));
                context.waitTick(); context.takeScreenshot("cartography-color-picker");
                context.runOnClient(client -> {
                    var screen = client.gui.screen();
                    int oldColor = 0xFF493426;
                    int size = Math.max(24, Math.min(144, screen.height - 176));
                    double left = screen.width / 2.0 - size / 2.0 - 12;
                    screen.mouseClicked(mouse(left + size * 0.72, 38 + size * 0.31, InputConstants.MOUSE_BUTTON_LEFT), false);
                    screen.mouseReleased(mouse(left + size * 0.72, 38 + size * 0.31, InputConstants.MOUSE_BUTTON_LEFT));
                    click(screen, "screen.veiled.cartography.apply");
                    if (!(client.gui.screen() instanceof MapCanvasEditorScreen)) throw new AssertionError("Color picker did not return to the persistent workspace");
                    if (paintColor(client.gui.screen(), "primary") == oldColor) throw new AssertionError("HSV selection did not update the primary color");
                });
                context.runOnClient(client -> {
                    var screen = client.gui.screen();
                    int oldColor = paintColor(screen, "secondary");
                    Object oldActive = paintActive(screen);
                    click(screen, "screen.veiled.cartography.secondary_color");
                    var picker = client.gui.screen();
                    int size = Math.max(24, Math.min(144, picker.height - 176));
                    double left = picker.width / 2.0 - size / 2.0 - 12;
                    picker.mouseClicked(mouse(left + size * 0.4, 38 + size * 0.6, InputConstants.MOUSE_BUTTON_LEFT), false);
                    picker.mouseReleased(mouse(left + size * 0.4, 38 + size * 0.6, InputConstants.MOUSE_BUTTON_LEFT));
                    click(picker, "gui.cancel");
                    if (paintColor(client.gui.screen(), "secondary") != oldColor
                            || paintActive(client.gui.screen()) != oldActive)
                        throw new AssertionError("Cancel changed local paint settings");
                });
                context.runOnClient(client -> {
                    var screen = client.gui.screen();
                    click(screen, "screen.veiled.cartography.text");
                    var position = screenPoint((MapCanvasEditorScreen) screen, new MapPoint(350.5, 350.5));
                    screen.mouseClicked(mouse(position.x(), position.y(), InputConstants.MOUSE_BUTTON_LEFT), false);
                    field(client.gui.screen(), "text").setValue("Color picker label");
                    String oldColor = field(client.gui.screen(), "color").getValue();
                    click(client.gui.screen(), "screen.veiled.cartography.choose_label_color");
                    var picker = client.gui.screen();
                    int size = Math.max(24, Math.min(144, picker.height - 176));
                    double left = picker.width / 2.0 - size / 2.0 - 12;
                    picker.mouseClicked(mouse(left + size * 0.8, 38 + size * 0.2, InputConstants.MOUSE_BUTTON_LEFT), false);
                    picker.mouseReleased(mouse(left + size * 0.8, 38 + size * 0.2, InputConstants.MOUSE_BUTTON_LEFT));
                    click(picker, "screen.veiled.cartography.apply");
                    var editor = (MapCanvasEditorScreen) client.gui.screen();
                    String selectedColor = field(editor, "color").getValue();
                    if (oldColor.equals(selectedColor)) throw new AssertionError("Label picker did not update the local form");
                    if (previewLabelColor(editor) != (Integer.parseInt(selectedColor.replace("#", ""), 16) | 0xFF000000))
                        throw new AssertionError("Canvas label preview did not use the form color");
                    if (!CartographyViewportTestView.editorOverlay("base").drawing().elements().isEmpty())
                        throw new AssertionError("Choosing a label color changed the map before Apply Label");
                    click(editor, "screen.veiled.cartography.apply_label");
                });
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()
                    && CartographyViewportTestView.editorOverlay("base").drawing().elements().stream()
                        .anyMatch(element -> element instanceof MapElement.Label label && label.text().equals("Color picker label")));
                context.waitFor(client -> !CartographyEditClient.pending());
                // Reconcile the accepted label form before opening another form.
                context.waitTick();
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
                    click(screen, "screen.veiled.cartography.hotspot");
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
                context.waitFor(client -> !CartographyEditClient.pending() && CartographyViewportTestView.editorLinkCounts(1));
                context.waitTick();
                context.runOnClient(client -> click(client.gui.screen(), "screen.veiled.map_editor.undo"));
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()
                    && CartographyViewportTestView.editorLinkCounts(0));
                context.waitTick();
                context.runOnClient(client -> click(client.gui.screen(), "screen.veiled.map_editor.redo"));
                context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending()
                    && CartographyViewportTestView.editorLinkCounts(1));
                CartographyViewportTestView.checkEditorLinks(context);
                context.waitTick();
                var workspace = context.computeOnClient(client -> client.gui.screen());
                var regionPage = context.computeOnClient(client -> ClientMapEditorState.cartographyPage());
                context.runOnClient(client -> click(client.gui.screen(), "screen.veiled.cartography.world_regions"));
                context.waitFor(client -> ClientMapEditorState.cartographyRegionsReady(regionPage)
                    && CartographyViewportTestView.regionControl(workspace, "region_name"));
                context.runOnClient(client -> {
                    field(client.gui.screen(), "region_name").setValue("Tower landing");
                    click(client.gui.screen(), "screen.veiled.cartography.capture_first");
                });
                context.waitFor(client -> client.gui.screen() == null);
                context.waitTicks(3);
                context.runOnClient(client -> pressG(client));
                context.waitFor(client -> client.gui.screen() == workspace && ClientMapEditorState.cartographyRegionsReady(regionPage)
                    && CartographyViewportTestView.regionControl(workspace, "capture_second"));
                context.runOnClient(client -> click(client.gui.screen(), "screen.veiled.cartography.capture_second"));
                CartographyViewportTestView.checkRegionEdit(context, regionPage);
                world.runOnServer(server -> {
                    var pageData = ServerRuntime.get(server).mapAdmin().status(self).definition().cartography().page(regionPage);
                    if (pageData.worldRegions().stream().noneMatch(region -> region.name().equals("Tower landing edited")))
                        throw new AssertionError("The edited region was missing from authoritative cartography");
                });
                context.runOnClient(client -> click(client.gui.screen(), "screen.veiled.cartography.draw"));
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
                                && widget.getY() + widget.getHeight() > screen.height - 26) throw new AssertionError("Side-panel widget overlaps the footer: "
                                    + widget.getMessage().getString() + " at " + widget.getX() + "," + widget.getY() + " size " + widget.getWidth() + "x" + widget.getHeight()
                                    + " screen=" + screen.width + "x" + screen.height);
                    });
                    context.waitFor(client -> ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending());
                    context.waitTick(); context.takeScreenshot("cartography-pixel-workspace-scale-" + scale);
                }
                world.runOnServer(server -> ServerRuntime.get(server).mapOperations().cancelMapEditor(server.getPlayerList().getPlayer(self)));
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
    private static int editorPixel(Minecraft client, int x, int y) {
        var demand = ((MapCanvasEditorScreen) client.gui.screen()).cartographyRasterDemand();
        if (demand == null) return 0;
        int detail = demand.window().detail();
        x >>= detail;
        y >>= detail;
        var address = new net.methanium.veiled.map.cartography.raster.RasterPageAddress(x / 32, y / 32, detail);
        var tile = ClientMapEditorState.cartographyTile(demand.page(), address);
        return tile == null ? 0 : tile.decode()[y % 32 * 32 + x % 32];
    }

    private static void pressG(Minecraft client) {
        KeyMapping.click(InputConstants.getKey(new KeyEvent(InputConstants.KEY_G, 0, 0)));
        ClientTickEvents.END_CLIENT_TICK.invoker().onEndTick(client);
    }
    private static void checkViewerSidebar(Screen screen) throws ReflectiveOperationException {
        var panel = viewerPanel(screen);
        var transformMethod = panel.getClass().getDeclaredMethod("transform"); transformMethod.setAccessible(true);
        var viewportMethod = panel.getClass().getDeclaredMethod("viewport"); viewportMethod.setAccessible(true);
        var before = (MapCanvasTransform) transformMethod.invoke(panel); var bounds = (UiRect) viewportMethod.invoke(panel);
        var center = before.toCanvas((bounds.left() + bounds.right()) / 2.0, (bounds.top() + bounds.bottom()) / 2.0);
        for (int i = 0; i < 2; i++) {
            click(panel, "screen.veiled.map.pages");
            if (i == 0 && !validationBadge(panel, " …")) throw new AssertionError("Unchecked pages were shown as validated");
            var after = (MapCanvasTransform) transformMethod.invoke(panel); var resized = (UiRect) viewportMethod.invoke(panel);
            var next = after.toCanvas((resized.left() + resized.right()) / 2.0, (resized.top() + resized.bottom()) / 2.0);
            if (after.scale() != before.scale() || Math.hypot(next.x() - center.x(), next.y() - center.y()) > 1e-8) throw new AssertionError("Sidebar toggle changed the viewed map position or zoom");
        }
    }
    private static PublishedCartographyBrowser browser(Screen screen) {
        return screen.children().stream().filter(PublishedCartographyBrowser.class::isInstance)
            .map(PublishedCartographyBrowser.class::cast).findFirst().orElseThrow();
    }

    private static void captureViewportPan(ClientGameTestContext context) {
        context.waitTicks(16);
        var point = context.computeOnClient(client -> {
            var panel = viewerPanel(client.gui.screen());
            return new MapPoint(panel.width / 2.0, panel.height / 2.0);
        });
        context.runOnClient(client -> client.gui.screen().mouseClicked(mouse(point.x(), point.y(), InputConstants.MOUSE_BUTTON_MIDDLE), false));
        for (int step = 1; step <= 12; step++) {
            double x = point.x() + step * 2, y = point.y() + step;
            context.runOnClient(client -> client.gui.screen().mouseDragged(mouse(x, y, InputConstants.MOUSE_BUTTON_MIDDLE), 2, 1));
            context.waitTick();
        }
        context.runOnClient(client -> client.gui.screen().mouseReleased(mouse(point.x() + 24, point.y() + 12, InputConstants.MOUSE_BUTTON_MIDDLE)));
        context.waitFor(client -> liveRasterVisible(viewerPanel(client.gui.screen())));
        context.takeScreenshot("cartography-viewport-panned");
        context.waitTicks(16);
    }
    private static boolean validationBadge(CartographyPanel panel, String badge) {
        return panel.children().stream().anyMatch(child -> child instanceof Button button && button.visible
            && button.getMessage().getString().endsWith(badge));
    }
    private static void captureValidation(ClientGameTestContext context, int start, int end) {
        if (!Boolean.getBoolean("veiled.captureCartographyValidation")) return;
        for (int frame = start; frame < end; frame++) {
            context.waitTick();
            context.takeScreenshot("cartography-validation-frame-%04d".formatted(frame));
        }
    }
    private static void checkEditorReturnDestination(Minecraft client) {
        var parent = new MapEditorScreen(); var first = ClientMapEditorState.cartographyPanel(parent);
        client.gui.setScreen(first); first.onClose();
        if (client.gui.screen() != parent) throw new AssertionError("Cartography did not return to its map editor");
        var second = ClientMapEditorState.cartographyPanel(null); client.gui.setScreen(second); second.onClose();
        if (first != second || client.gui.screen() != null) throw new AssertionError("G retained an old return destination");
        client.gui.setScreen(ClientMapEditorState.cartographyPanel(parent)); first.onClose();
        if (client.gui.screen() != parent) throw new AssertionError("Map editor retained the G return destination");
        var issue = new net.methanium.veiled.network.view.cartography.MapEditorIssueView(net.methanium.veiled.map.validation.IssueSeverity.WARNING,
            "cartography.projection", "cartography.pages[0].projection", List.of(), "cartography", null, null, new CartographyIssueTarget("base", "", "projection"));
        var current = ClientMapEditorState.view();
        var pass = net.methanium.veiled.map.authoring.diagnostic.ValidationPass.CARTOGRAPHY;
        var stamp = new net.methanium.veiled.map.authoring.diagnostic.ValidationStamp(current.draftRevision(),
            current.evidence().current().worldRevision(), current.cartography().revision());
        var evidence = new net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence(
            stamp, java.util.Map.of(pass, stamp), List.of(pass), current.evidence().positionalGeneration());
        ClientMapEditorState.update(new net.methanium.veiled.network.view.cartography.MapEditorView(current.sessionId(), current.draftRevision(),
            current.viewRevision(), current.mapId(), current.displayName(), current.levelId(), current.playArea(), current.verticalBounds(),
            current.daySpawn(), current.slots(), current.executionPositions(), List.of(issue), current.meetingArea(), current.dirty(),
            current.canUndo(), current.canRedo(), current.gameDefaults(), current.editorNames(), current.saving(), current.undoAuthor(),
            current.cartography(), current.kind(), current.spatial(), current.panorama(), evidence, current.saveProgress(), current.pathSource()));
        try {
            var focus = MapEditorScreen.class.getDeclaredMethod("focusIssue", net.methanium.veiled.network.view.cartography.MapEditorIssueView.class); focus.setAccessible(true); focus.invoke(parent, issue);
            client.gui.screen().tick(); field(client.gui.screen(), "blocks_per_pixel");
            if (!"base".equals(ClientMapEditorState.cartographyPage())) throw new AssertionError("Validation opened the wrong page");
            click(client.gui.screen(), "screen.veiled.cartography.draw");
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
        finally { ClientMapEditorState.update(current); }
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
    private static EditBox field(Screen screen, String key) {
        return screen.children().stream().filter(child -> child instanceof EditBox box && box.getMessage().getString().equals(Component.translatable("screen.veiled.cartography." + key).getString()))
            .map(EditBox.class::cast).findFirst().orElseThrow();
    }
    private static Object paintSettings(Screen screen) {
        try {
            var field = MapCanvasEditorScreen.class.getDeclaredField("paint");
            field.setAccessible(true);
            return field.get(screen);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static int paintColor(Screen screen, String slot) {
        try {
            var field = paintSettings(screen).getClass().getDeclaredField(slot);
            field.setAccessible(true);
            return field.getInt(paintSettings(screen));
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static Object paintActive(Screen screen) {
        try {
            var field = paintSettings(screen).getClass().getDeclaredField("active");
            field.setAccessible(true);
            return field.get(paintSettings(screen));
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static MapPoint screenPoint(MapCanvasEditorScreen screen, MapPoint point) {
        try {
            var ownerField = MapCanvasEditorScreen.class.getDeclaredField("viewport");
            ownerField.setAccessible(true);
            Object owner = ownerField.get(screen);
            var field = owner.getClass().getDeclaredField("transform");
            field.setAccessible(true);
            return ((MapCanvasTransform) field.get(owner)).toScreen(point);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static int previewLabelColor(MapCanvasEditorScreen screen) {
        try {
            var inspectorField = MapCanvasEditorScreen.class.getDeclaredField("elementInspector");
            inspectorField.setAccessible(true);
            Object inspector = inspectorField.get(screen);
            var method = inspector.getClass().getDeclaredMethod("previewLabel");
            method.setAccessible(true);
            return ((MapElement.Label) method.invoke(inspector)).color();
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
}
