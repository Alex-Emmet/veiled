package net.methanium.veiled.client.screen;
import net.methanium.veiled.client.screen.cartography.editor.MapEditorTestAccess;

import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterClientGameTest;

import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.client.*;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.network.payload.gameplay.feedback.ActionResultPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;

@SuppressWarnings("UnstableApiUsage")
public final class EditorPanelClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            var operator = new net.methanium.veiled.fixtures.OperatorElevation();
            try {
            context.waitFor(client -> client.player != null && ClientInventoryPolicyState.restricted());
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                ServerRuntime.get(server).connections().explicitlyLeave(player.getUUID(), player.getPlainTextName());
            });
            context.waitFor(client -> !ClientInventoryPolicyState.restricted());
            context.runOnClient(client -> client.gui.setScreen(new InventoryScreen(client.player)));
            context.waitTick();
            context.runOnClient(client -> {
                if (!(client.gui.screen() instanceof InventoryScreen)) throw new AssertionError(
                    "Nonparticipant lost vanilla inventory: screen=" + (client.gui.screen() == null ? "null" : client.gui.screen().getClass().getName())
                    + ", restricted=" + ClientInventoryPolicyState.restricted()
                    + ", setupAllowed=" + ClientLobbySetupAccessState.canOpen()
                    + ", ordinaryObserver=" + ClientAudienceState.isLocalOrdinaryObserver()
                    + ", inGame=" + ClientGameState.inGame() + ", creative=" + client.player.isCreative());
                client.gui.setScreen(null);
            });
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                ServerRuntime.get(server).connections().explicitlyJoin(player.getUUID(), player.getPlainTextName());
                operator.grant(server, player);
            });
            context.waitFor(client -> ClientLobbySetupAccessState.canOpen());
            world.runOnServer(server -> ServerRuntime.get(server).mapOperations().createMapEditor(
                server.getPlayerList().getPlayers().getFirst(), "ui_editor_" + java.util.UUID.randomUUID().toString().replace("-", ""), 3));
            context.waitFor(client -> ClientMapEditorState.view() != null && client.player.isCreative() && !ClientInventoryPolicyState.restricted());
            context.runOnClient(client -> client.gui.setScreen(new InventoryScreen(client.player)));
            context.waitFor(client -> client.gui.screen() instanceof CreativeModeInventoryScreen);
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                var mapping = java.util.Arrays.stream(client.options.keyMappings)
                    .filter(key -> key.getName().equals("key.veiled.nominate")).findFirst().orElseThrow();
                var original = mapping.saveString();
                try {
                    mapping.setKey(com.mojang.blaze3d.platform.InputConstants.getKey("key.keyboard.p"));
                    var hint = Component.translatable("hud.veiled.map_editor.enable_paths_hint", VeiledKeyMappings.pointingKeyLabel());
                    if (!hint.getString().contains(mapping.getTranslatedKeyMessage().getString()) || hint.getString().startsWith("N ·"))
                        throw new AssertionError("Editor hint ignored the remapped path editor key");
                    mapping.setKey(com.mojang.blaze3d.platform.InputConstants.UNKNOWN);
                    if (!VeiledKeyMappings.pointingKeyLabel().getString().equals(mapping.getTranslatedKeyMessage().getString()))
                        throw new AssertionError("Unbound path editor hint fell back to the default key");
                } finally {
                    mapping.setKey(com.mojang.blaze3d.platform.InputConstants.getKey(original));
                    net.minecraft.client.KeyMapping.resetMapping();
                }
                net.minecraft.client.KeyMapping.click(com.mojang.blaze3d.platform.InputConstants.getKey(
                    new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_N, 0, 0)));
                net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.invoker().onEndTick(client);
            });
            context.waitTick();
            context.runOnClient(client -> {
                if (!net.methanium.veiled.client.editor.navigation.PathEditorTool.enabled()) throw new AssertionError("Remapped key did not enable the path editor");
                net.methanium.veiled.client.editor.navigation.PathEditorTool.setEnabled(false);
                var pause = new net.minecraft.client.gui.screens.PauseScreen(true);
                client.gui.setScreen(pause);
                var editor = button(pause, "screen.veiled.map_editor.title");
                for (var child : pause.children()) if (child instanceof AbstractWidget other && other != editor && other.visible
                        && editor.getX() < other.getX() + other.getWidth() && editor.getX() + editor.getWidth() > other.getX()
                        && editor.getY() < other.getY() + other.getHeight() && editor.getY() + editor.getHeight() > other.getY())
                    throw new AssertionError("Pause editor button overlaps another control");
                click(pause, "screen.veiled.map_editor.title");
                if (client.gui.screen() != ClientMapEditorState.panel()) throw new AssertionError("Pause menu did not reopen the retained panel");
            });
            context.runOnClient(client -> {
                var session = ClientMapEditorState.view().sessionId();
                ClientMapEditorState.select(EditorTarget.daySpawn());
                client.gui.setScreen(ClientMapEditorState.panel());
                var panel = ClientMapEditorState.panel();
                click(panel, "screen.veiled.map_editor.tab.rules");
                var field = firstField(panel);
                panel.setFocused(field);
                field.setValue("Unfinished local HN draft");
                field.setCursorPosition(5);
                click(panel, "screen.veiled.map_editor.tab.save");
                for (String key : List.of("save_draft", "save_draft_exit", "save", "save_exit"))
                    if (button(panel, "screen.veiled.map_editor." + key).active)
                        throw new AssertionError("Pending name must block " + key);
                click(panel, "screen.veiled.map_editor.tab.rules");
                panel.setFocused(firstField(panel));
                firstField(panel).setCursorPosition(5);
                panel.onClose();
                if (ClientMapEditorState.view() == null || !ClientMapEditorState.view().sessionId().equals(session))
                    throw new AssertionError("Closing the panel released the editor session");
                client.gui.setScreen(ClientMapEditorState.panel());
                if (!firstField(panel).getValue().equals("Unfinished local HN draft") || firstField(panel).getCursorPosition() != 5)
                    throw new AssertionError("Reopening lost local text or cursor: " + firstField(panel).getValue()
                        + " at " + firstField(panel).getCursorPosition());
                click(panel, "screen.veiled.map_editor.tab.locations");
                click(panel, "screen.veiled.map_editor.tab.rules");
                if (!firstField(panel).getValue().equals("Unfinished local HN draft")) throw new AssertionError("Tab change lost local text");
                panel.setFocused(firstField(panel));
                net.minecraft.client.KeyMapping.click(com.mojang.blaze3d.platform.InputConstants.getKey(
                    new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_N, 0, 0)));
                net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.invoker().onEndTick(client);
            });
            context.waitTick();
            context.runOnClient(client -> {
                if (net.methanium.veiled.client.editor.navigation.PathEditorTool.enabled()) throw new AssertionError("Typing N in the editor toggled the path tool");
            });
            world.runOnServer(server -> ServerRuntime.get(server).mapAdmin().setMapRadius(
                server.getPlayerList().getPlayers().getFirst(), 4));
            context.waitFor(client -> ClientMapEditorState.view().playArea().radius() == 4);
            context.runOnClient(client -> {
                var panel = ClientMapEditorState.panel(); panel.tick();
                if (hasButton(panel, "screen.veiled.map_editor.use_server")) throw new AssertionError("Unrelated edit caused a field conflict");
            });
            world.runOnServer(server -> ServerRuntime.get(server).mapAdmin().setDisplayName(
                server.getPlayerList().getPlayers().getFirst(), "Authoritative remote name"));
            context.waitFor(client -> ClientMapEditorState.view().displayName().equals("Authoritative remote name"));
            context.runOnClient(client -> {
                var panel = ClientMapEditorState.panel(); panel.tick();
                if (!hasButton(panel, "screen.veiled.map_editor.use_server")) throw new AssertionError("Concurrent name edit has no conflict controls");
                if (!firstField(panel).getValue().equals("Unfinished local HN draft")) throw new AssertionError("Remote edit overwrote local input");
                revealAndClick(panel, "screen.veiled.map_editor.keep_local");
                if (hasButton(panel, "screen.veiled.map_editor.use_server")) throw new AssertionError("Rebase did not resolve conflict");
                panel.onClose(); client.gui.setScreen(panel);
                if (!firstField(panel).getValue().equals("Unfinished local HN draft")) throw new AssertionError("Rebase discarded local value");
                for (int[] size : List.of(new int[] {320, 240}, new int[] {426, 240}, new int[] {640, 360}, new int[] {854, 480})) {
                    panel.resize(size[0], size[1]);
                    for (var tab : MapEditorTestAccess.tabs()) {
                        click(panel, tab);
                        for (int step = 0; step < 18; step++) {
                            net.methanium.veiled.client.ScreenBoundsTestAccess.assertBounds(panel, "Editor widget outside viewport");
                            panel.mouseScrolled(size[0] / 2.0, MapEditorTestAccess.contentTop(size[0], size[1]) + 4, 0, -1);
                        }
                    }
                }
                panel.resize(client.getWindow().getGuiScaledWidth(), client.getWindow().getGuiScaledHeight());
                click(panel, "screen.veiled.map_editor.tab.rules");
                if (!EditorTarget.daySpawn().equals(ClientMapEditorState.selectedTarget())) throw new AssertionError("Tabs lost the selected marker");
            });
            world.runOnServer(server -> ServerRuntime.get(server).mapAdmin().setDisplayName(
                server.getPlayerList().getPlayers().getFirst(), "Another remote value"));
            context.waitFor(client -> ClientMapEditorState.view().displayName().equals("Another remote value"));
            context.runOnClient(client -> {
                var panel = ClientMapEditorState.panel(); panel.tick();
                revealAndClick(panel, "screen.veiled.map_editor.use_server");
                click(panel, "screen.veiled.map_editor.tab.locations");
                click(panel, "screen.veiled.map_editor.tab.rules");
                if (!firstField(panel).getValue().equals("Another remote value")) throw new AssertionError("Accept server value did not replace local input");
                firstField(panel).setValue("Final local name");
                click(panel, "screen.veiled.map_editor.set_display_name");
            });
            context.waitFor(client -> ClientMapEditorState.view().displayName().equals("Final local name"));
            context.runOnClient(client -> {
                var panel = ClientMapEditorState.panel(); panel.tick();
                click(panel, "screen.veiled.map_editor.tab.save");
                if (!button(panel, "screen.veiled.map_editor.save_draft").active)
                    throw new AssertionError("Acknowledged field still blocks saving");
                revealAndClick(panel, "screen.veiled.map_editor.save_draft");
            });
            context.waitFor(client -> !ClientMapEditorState.view().saving() && !ClientMapEditorState.view().dirty());
            world.runOnServer(server -> ServerRuntime.get(server).mapAdmin().addSlot(server.getPlayerList().getPlayers().getFirst()));
            context.waitFor(client -> ClientMapEditorState.view().slots().size() == 1);
            context.runOnClient(client -> {
                var panel = ClientMapEditorState.panel(); panel.tick();
                ClientMapEditorState.select(new EditorTarget(net.methanium.veiled.map.authoring.target.EditorTargetKind.HOUSE, 0));
                click(panel, "screen.veiled.map_editor.tab.ordering");
                click(panel, "screen.veiled.map_editor.remove_slot");
                if (!(client.gui.screen() instanceof net.minecraft.client.gui.screens.ConfirmScreen)) throw new AssertionError("Slot removal needs confirmation");
            });
            world.runOnServer(server -> ServerRuntime.get(server).mapAdmin().setMapRadius(server.getPlayerList().getPlayers().getFirst(), 5));
            context.waitFor(client -> ClientMapEditorState.view().playArea().radius() == 5);
            context.runOnClient(client -> {
                click(client.gui.screen(), "gui.yes");
                if (ClientUiState.lastError() == null || !ClientUiState.lastError().action().equals("map_editor_remove"))
                    throw new AssertionError("Stale destructive confirmation was not rejected");
                ClientUiState.clear(client);
                if (ClientMapEditorState.view().slots().size() != 1) throw new AssertionError("Stale removal changed the map");
            });
            world.runOnServer(server -> ServerPlayNetworking.send(server.getPlayerList().getPlayers().getFirst(),
                new ActionResultPayload("editor_test", false, "screen.veiled.map_editor.title", List.of(),
                    "screen.veiled.map_editor.stale_confirmation", List.of(), List.of())));
            context.waitFor(client -> ClientUiState.lastError() != null && ClientUiState.lastError().action().equals("editor_test"));
            context.waitTicks(50);
            context.runOnClient(client -> {
                if (ClientGameState.inGame() || ClientUiState.lastError() == null) throw new AssertionError("Error was lost outside a match");
                var panel = ClientMapEditorState.panel();
                panel.resize(panel.width, panel.height);
            });
            context.waitTick();
            context.takeScreenshot("editor-persistent-rejection");
            context.runOnClient(client -> {
                click(client.gui.screen(), "hud.veiled.notification.dismiss");
                if (ClientUiState.lastError() != null) throw new AssertionError("Error dismissal failed");
                client.gui.setScreen(null);
            });
            world.runOnServer(server -> ServerPlayNetworking.send(server.getPlayerList().getPlayers().getFirst(),
                new ActionResultPayload("gameplay_test", false, "screen.veiled.map_editor.title", List.of(),
                    "screen.veiled.map_editor.stale_confirmation", List.of(), List.of())));
            context.waitFor(client -> client.gui.screen() instanceof VeiledErrorScreen);
            context.runOnClient(client -> {
                var inbox = (VeiledErrorScreen) client.gui.screen();
                long selected = inbox.selectedNoticeId();
                long other = ClientUiState.showError("gameplay_test", Component.literal("Second operation"),
                    Component.literal("A different cause"), List.of(Component.literal("Details\n".repeat(150))));
                inbox.tick();
                if (inbox.selectedNoticeId() != selected || ClientUiState.errorCount() != 2)
                    throw new AssertionError("New error changed the selected notice or replaced an existing error");
                inbox.onClose();
                if (ClientUiState.errorCount() != 2) throw new AssertionError("Escape acknowledged errors");
                client.gui.setScreen(new VeiledErrorScreen(null));
                inbox = (VeiledErrorScreen) client.gui.screen();
                if (inbox.selectedNoticeId() != other) throw new AssertionError("Inbox did not select the expected error");
                for (int[] size : new int[][]{{320, 240}, {426, 240}, {640, 360}}) {
                    inbox.resize(size[0], size[1]);
                    net.methanium.veiled.client.ScreenBoundsTestAccess.assertBounds(inbox, "Editor widget outside viewport");
                    inbox.mouseScrolled(50, 50, 0, -100);
                }
                click(inbox, "hud.veiled.notification.dismiss");
                if (ClientUiState.errorCount() != 1 || ClientUiState.lastError().id() != selected)
                    throw new AssertionError("Dismiss removed a different error");
                click(inbox, "hud.veiled.notification.dismiss");
                if (ClientUiState.errorCount() != 0) throw new AssertionError("Final error was not acknowledged");
            });
            world.runOnServer(server -> ServerRuntime.get(server).mapOperations().cancelMapEditor(server.getPlayerList().getPlayers().getFirst()));
            context.waitFor(client -> ClientMapEditorState.view() == null && ClientInventoryPolicyState.restricted());
            } finally {
                world.runOnServer(operator::restore);
            }
        }
    }

    private static EditBox firstField(Screen screen) {
        return screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
    }
    private static boolean hasButton(Screen screen, String key) {
        return screen.children().stream().anyMatch(child -> child instanceof Button button
            && button.getMessage().getString().equals(Component.translatable(key).getString()));
    }
    private static void revealAndClick(Screen screen, String key) {
        for (int i = 0; i < 30; i++) {
            var button = button(screen, key);
            if (button.visible) { click(screen, key); return; }
            screen.mouseScrolled(screen.width / 2.0, MapEditorTestAccess.contentTop(screen.width, screen.height) + 2, 0, -1);
        }
        throw new AssertionError("Could not scroll to " + key);
    }
    private static Button button(Screen screen, String key) {
        return screen.children().stream().filter(child -> child instanceof Button b
            && b.getMessage().getString().equals(Component.translatable(key).getString())).map(Button.class::cast).findFirst().orElseThrow();
    }
    private static void click(Screen screen, String key) {
        var button = button(screen, key);
        if (!button.visible) throw new AssertionError("Button is clipped: " + key);
        screen.mouseClicked(BookAndLetterClientGameTest.click(button.getX() + button.getWidth() / 2, button.getY() + button.getHeight() / 2), false);
    }

}
