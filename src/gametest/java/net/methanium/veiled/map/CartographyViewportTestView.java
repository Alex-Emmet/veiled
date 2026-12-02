package net.methanium.veiled.map;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.client.cartography.ClientCartographyState;
import net.methanium.veiled.client.cartography.ClientLiveCartographyState;
import net.methanium.veiled.client.cartography.ClientLiveMapViewport;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.client.screen.cartography.render.MapRasterPages;
import net.methanium.veiled.client.screen.cartography.support.CartographyLinksScreen;
import net.methanium.veiled.client.screen.cartography.viewer.CartographyPanel;
import net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Root;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Scope;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

@SuppressWarnings("UnstableApiUsage")
public final class CartographyViewportTestView {
    private CartographyViewportTestView() {}

    public static void attach(MinecraftServer server, UUID playerId, SpatialContextId lobby, CartographyDefinition source) {
        var player = server.getPlayerList().getPlayer(playerId);
        var contexts = ServerRuntime.get(server).spatialContexts();
        var view = new SpatialContextView(lobby, SpatialContextKind.PUBLIC_LOBBY,
            player.level().dimension().identifier().toString(), "cartography-test-lobby", 1, 1);
        long sequence = contexts.attach(player, view).contextSequence();
        contexts.publish(server);
        var page = source.pages().getFirst();
        var book = new CartographyDefinition(page.id(), false, source.fallback(), List.of(page));
        ServerPlayNetworking.send(player, new Root(new Scope(lobby.value(), sequence, 1, UUID.randomUUID()),
            LiveMapPagesCodec.root(book)));
    }

    public static String open(ClientGameTestContext context, SpatialContextId lobby, Consumer<Minecraft> openMap) {
        context.waitFor(client -> ClientSpatialState.context() != null && lobby.equals(ClientSpatialState.context().id())
            && ClientLiveCartographyState.viewable(client.level.dimension().identifier().toString())
            && ClientCartographyState.previewReady() && ClientCartographyState.previewBook().page("interior").width() == 1024);
        var previewIdentity = context.computeOnClient(client -> {
            var root = ClientCartographyState.previewBook();
            if (root.pages().stream().anyMatch(page -> !page.drawing().pixels().tiles().isEmpty()
                    || !page.drawing().elements().isEmpty())) {
                throw new AssertionError("The selected upcoming root initialized raster or overlay data");
            }
            openMap.accept(client);
            if (!(client.gui.screen() instanceof MapViewerScreen)) throw new AssertionError("G did not open the public lobby map");
            return ClientCartographyState.previewIdentity();
        });
        if (Boolean.getBoolean("veiled.captureCartographyViewport")) context.waitTicks(12);
        context.runOnClient(client -> click(
            viewerPanel(client.gui.screen()), "screen.veiled.map.upcoming"));
        if (Boolean.getBoolean("veiled.captureCartographyViewport")) context.waitTicks(12);
        context.runOnClient(client -> {
            var panel = (CartographyPanel) client.gui.screen();
            click(panel, "screen.veiled.map.pages");
            openInterior(panel);
        });
        context.waitFor(client -> client.gui.screen() instanceof CartographyPanel panel
            && liveRasterVisible(panel)
            && liveViewport(panel).projected(ClientCartographyState.previewBook().page("interior"))
                .drawing().elements().stream().anyMatch(element -> element.id().equals("interior-label")));
        context.takeScreenshot("cartography-upcoming-large");
        if (Boolean.getBoolean("veiled.captureCartographyViewport")) context.waitTicks(20);
        return previewIdentity;
    }

    public static void awaitReplacement(ClientGameTestContext context, SpatialContextId lobby, String previewIdentity) {
        context.waitFor(client -> client.gui.screen() instanceof MapViewerScreen && ClientCartographyState.previewReady()
            && !previewIdentity.equals(ClientCartographyState.previewIdentity()));
        if (Boolean.getBoolean("veiled.captureCartographyViewport")) context.waitTicks(12);
        context.runOnClient(client -> {
            var spatial = ClientSpatialState.context();
            if (spatial == null || !lobby.equals(spatial.id()) || ClientLiveCartographyState.book() == null)
                throw new AssertionError("Changing the upcoming map retired the lobby cartography context");
            client.gui.screen().onClose();
        });
    }

    public static boolean editorLinkCounts(int expected) {
        if (!ClientMapEditorState.cartographyReady()) return false;
        var book = ClientMapEditorState.cartography();
        var graph = ClientMapEditorState.cartographyGraph(book.basePageId());
        return graph != null && book.pages().size() == 2 && book.pages().stream().allMatch(page ->
            graph.pairs().stream().filter(pair -> pair.sourcePageId().equals(page.id())).mapToInt(pair -> pair.count()).sum() == expected);
    }

    public static MapPage editorOverlay(String page) {
        return ClientMapEditorState.cartographyOverlayPage(ClientMapEditorState.cartography().page(page));
    }

    public static void checkEditorPreview(ClientGameTestContext context) {
        var previewOrigin = context.computeOnClient(client -> client.gui.screen());
        context.runOnClient(client -> {
            click(previewOrigin, "screen.veiled.cartography.global_settings");
            click(previewOrigin, "screen.veiled.cartography.preview_player");
        });
        context.waitFor(client -> client.gui.screen() instanceof MapViewerScreen);
        context.runOnClient(client -> {
            var preview = client.gui.screen();
            viewerPanel(preview).mouseScrolled(preview.width / 2.0, preview.height / 2.0, 0, 7);
        });
        var previewTile = new RasterPageAddress(8, 8, 0);
        context.waitFor(client -> ClientMapEditorState.cartographyTile("base", previewTile) != null);
        context.takeScreenshot("cartography-editor-player-preview");
        context.runOnClient(client -> {
            client.gui.screen().onClose();
            if (client.gui.screen() != previewOrigin) throw new AssertionError("Preview did not return to the same workspace");
        });
    }

    public static CartographyPanel viewerPanel(Screen screen) {
        return screen.children().stream().filter(CartographyPanel.class::isInstance).map(CartographyPanel.class::cast)
            .findFirst().orElseThrow();
    }

    public static void checkEditorLinks(ClientGameTestContext context) {
        var workspace = context.computeOnClient(client -> client.gui.screen());
        boolean capture = Boolean.getBoolean("veiled.captureCartographyViewport");
        if (capture) {
            context.runOnClient(client -> client.gui.toastManager().clear());
            context.takeScreenshot("cartography-editor-link-graph-before");
            context.waitTicks(10);
        }
        context.runOnClient(client -> {
            click(workspace, "screen.veiled.cartography.global_settings");
            click(workspace, "screen.veiled.cartography.link_graph");
            if (!(client.gui.screen() instanceof CartographyLinksScreen)) {
                throw new AssertionError("The editor did not open its page graph");
            }
        });
        if (capture) context.waitTicks(14);
        context.runOnClient(client -> {
            var graph = client.gui.screen();
            var search = graph.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                .findFirst().orElseThrow();
            search.setValue("Tower stairs");
        });
        context.waitFor(client -> graphRow(client.gui.screen()) != null);
        context.takeScreenshot("cartography-editor-link-graph");
        if (capture) context.waitTicks(16);
        context.runOnClient(client -> clickLiteral(client.gui.screen(), graphRow(client.gui.screen()).getMessage().getString()));
        context.waitFor(client -> client.gui.screen() == workspace && workspace.children().stream()
            .anyMatch(child -> child instanceof EditBox box && box.getValue().equals("Tower stairs")));
        if (capture) {
            context.takeScreenshot("cartography-editor-link-graph-selected");
            context.waitTicks(10);
        }
    }

    private static Button graphRow(Screen screen) {
        return screen instanceof CartographyLinksScreen ? screen.children().stream()
            .filter(child -> child instanceof Button button && button.visible && button.getMessage().getString().contains(" / Tower stairs"))
            .map(Button.class::cast).findFirst().orElse(null) : null;
    }

    public static void checkRegionEdit(ClientGameTestContext context, String pageId) {
        String originalName = "Tower landing";
        String editedName = "Tower landing edited";
        context.waitFor(client -> ClientMapEditorState.cartographyRegionsReady(pageId) && regions(pageId).stream()
            .anyMatch(region -> region.name().equals(originalName)));
        String regionId = context.computeOnClient(client -> regions(pageId).stream()
            .filter(region -> region.name().equals(originalName)).findFirst().orElseThrow().id());
        context.waitFor(client -> hasRegionRow(client.gui.screen(), originalName));
        context.runOnClient(client -> clickLiteral(client.gui.screen(), originalName));
        context.waitFor(client -> {
            var name = regionName(client.gui.screen());
            return name != null && name.getValue().equals(originalName);
        });
        if (Boolean.getBoolean("veiled.captureCartographyViewport")) context.waitTicks(14);
        context.runOnClient(client -> {
            var screen = client.gui.screen();
            Objects.requireNonNull(regionName(screen)).setValue(editedName);
            click(screen, "screen.veiled.cartography.apply");
        });
        context.waitFor(client -> ClientMapEditorState.cartographyRegionsReady(pageId) && regions(pageId).stream()
            .anyMatch(region -> region.id().equals(regionId) && region.name().equals(editedName)));
        context.waitFor(client -> hasRegionRow(client.gui.screen(), editedName));
        context.takeScreenshot("cartography-editor-region-edit");
        if (Boolean.getBoolean("veiled.captureCartographyViewport")) context.waitTicks(16);
    }

    private static boolean hasRegionRow(Screen screen, String name) {
        return screen != null && screen.children().stream()
            .anyMatch(child -> child instanceof Button button && button.getMessage().getString().equals(name));
    }

    private static EditBox regionName(Screen screen) {
        if (screen == null) return null;
        String label = Component.translatable("screen.veiled.cartography.region_name").getString();
        return screen.children().stream().filter(child -> child instanceof EditBox box && box.getMessage().getString().equals(label))
            .map(EditBox.class::cast).findFirst().orElse(null);
    }

    private static List<MapWorldRegion> regions(String pageId) {
        var page = ClientMapEditorState.cartography().page(pageId);
        return ClientMapEditorState.cartographyRegionPage(page).worldRegions();
    }

    private static Button pageRow(CartographyPanel panel, String prefix) {
        return panel.children().stream().filter(child -> child instanceof Button button && button.visible
                && button.getMessage().getString().startsWith(prefix))
            .map(Button.class::cast).findFirst().orElse(null);
    }

    public static void openInterior(CartographyPanel panel) {
        var row = pageRow(panel, "Int");
        if (row == null) {
            var first = Objects.requireNonNull(pageRow(panel, "> Vi"), "Missing village page row");
            panel.mouseScrolled(first.getX() + first.getWidth() / 2.0, first.getY() + first.getHeight() / 2.0, 0, -1);
            row = Objects.requireNonNull(pageRow(panel, "Int"), "Missing interior page row after scroll");
        }
        clickLiteral(panel, row.getMessage().getString());
    }

    public static boolean liveRasterVisible(CartographyPanel panel) {
        var live = liveViewport(panel);
        return live != null && visibleRaster(live).stream().anyMatch(position -> live.tile(position) != null);
    }

    public static boolean liveRasterComplete(CartographyPanel panel) {
        var live = liveViewport(panel);
        if (live == null) return false;

        var positions = visibleRaster(live);
        return !positions.isEmpty() && positions.stream().allMatch(position -> live.tile(position) != null);
    }

    private static List<RasterPageAddress> visibleRaster(ClientLiveMapViewport live) {
        try {
            var rasterWindow = ClientLiveMapViewport.class.getDeclaredField("rasterWindow");
            rasterWindow.setAccessible(true);
            var window = (MapRasterPages.Window) rasterWindow.get(live);
            return window == null ? List.of() : window.positions();
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    public static ClientLiveMapViewport liveViewport(CartographyPanel panel) {
        try {
            var field = CartographyPanel.class.getDeclaredField("liveViewport");
            field.setAccessible(true);
            return (ClientLiveMapViewport) field.get(panel);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    public static boolean regionControl(Screen workspace, String key) {
        var label = Component.translatable("screen.veiled.cartography." + key);
        return workspace.children().stream().anyMatch(child -> child instanceof net.minecraft.client.gui.components.AbstractWidget widget
            && widget.getMessage().equals(label));
    }

    public static void click(Screen screen, String key) {
        clickLiteral(screen, Component.translatable(key).getString());
    }

    public static void clickLiteral(Screen screen, String label) {
        for (int attempt = 0; attempt < 40; attempt++) {
            var button = screen.children().stream().filter(child -> child instanceof Button value && value.visible && value.getMessage().getString().equals(label))
                .map(Button.class::cast).findFirst().orElse(null);
            if (button != null) {
                if (!button.active) throw new AssertionError("Control is disabled: " + label);
                var event = new MouseButtonEvent(button.getX() + button.getWidth() / 2.0, button.getY() + 10,
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
                screen.mouseClicked(event, false);
                return;
            }
            screen.mouseScrolled(screen.width - 20, screen.height / 2.0, 0, -1);
        }
        throw new AssertionError("Missing visible control: " + label);
    }
}
