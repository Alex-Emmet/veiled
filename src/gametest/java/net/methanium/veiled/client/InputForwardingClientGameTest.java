package net.methanium.veiled.client;

import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.photography.*;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import java.util.List;
import java.util.UUID;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterScreen;
import net.methanium.veiled.client.screen.inventory.VeiledScreen;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

@SuppressWarnings("UnstableApiUsage")
public final class InputForwardingClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null && ClientBookReferenceState.view() != null);
            context.waitFor(client -> client.gui.screen() == null);
            context.runOnClient(client -> checkCameraInput(client));
            context.runOnClient(client -> {
                ClientGameState.update(view(client.player.getUUID()));
                var screen = new VeiledScreen(new net.methanium.veiled.server.item.inventory.VeiledInventoryMenu(
                    client.player.containerMenu.containerId, client.player.getInventory()), client.player,
                    Component.translatable("screen.veiled.main"));
                client.gui.setScreen(screen);
                if (!VeiledMenuInput.allowMovement(client, screen) || !VeiledMenuInput.allowGameplayHotkeys(client, screen))
                    throw new AssertionError("Veiled screen did not opt into gameplay input");
                var edit = new EditBox(client.font, 100, 100, 100, 20, Component.literal("Search"));
                Screens.getWidgets(screen).add(edit);
                ScreenKeyboardEvents.beforeKeyPress(screen).invoker().beforeKeyPress(screen, new KeyEvent(InputConstants.KEY_W, 0, 0));
                if (!client.options.keyUp.isDown()) throw new AssertionError("Movement was not forwarded");
                screen.setFocused(edit);
                if (VeiledMenuInput.allowMovement(client, screen) || VeiledMenuInput.allowGameplayHotkeys(client, screen))
                    throw new AssertionError("Typing permits gameplay input");
                ScreenKeyboardEvents.beforeKeyRelease(screen).invoker().beforeKeyRelease(screen, new KeyEvent(InputConstants.KEY_W, 0, 0));
                if (client.options.keyUp.isDown()) throw new AssertionError("Focus change left movement stuck");
                ClientUiState.clear(client);
                for (int key : new int[] { InputConstants.KEY_H, InputConstants.KEY_N }) {
                    var event = new KeyEvent(key, 0, 0);
                    ScreenKeyboardEvents.beforeKeyPress(screen).invoker().beforeKeyPress(screen, event);
                    KeyMapping.click(InputConstants.getKey(event));
                }
                net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.invoker().onEndTick(client);
            });
            context.waitTicks(5);
            context.runOnClient(client -> {
                if (ClientUiState.lastError() != null) throw new AssertionError("Typing H/N dispatched a server action");
                ClientGameState.update(view(client.player.getUUID()));
                var book = new BookAndLetterScreen<>(client.player.containerMenu, client.player);
                client.gui.setScreen(book);
                if (!VeiledMenuInput.allowMovement(client, book) || VeiledMenuInput.allowGameplayHotkeys(client, book))
                    throw new AssertionError("Role-book input policy is incorrect");
                client.gui.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ignored -> {}, Component.literal("Confirm"), Component.empty()));
                if (VeiledMenuInput.allowMovement(client, client.gui.screen()) || VeiledMenuInput.allowGameplayHotkeys(client, client.gui.screen()))
                    throw new AssertionError("Confirmation forwarded gameplay input");
                var screen = new VeiledScreen(new net.methanium.veiled.server.item.inventory.VeiledInventoryMenu(
                    client.player.containerMenu.containerId, client.player.getInventory()), client.player,
                    Component.translatable("screen.veiled.main"));
                client.gui.setScreen(screen);
                for (int[] size : new int[][] { {320, 240}, {426, 240}, {640, 360}, {854, 480} }) {
                    screen.resize(size[0], size[1]);
                    net.methanium.veiled.client.ScreenBoundsTestAccess.assertBounds(screen, "Action widget outside viewport");
                    var selector = screen.children().stream().filter(child -> child instanceof Button button
                        && button.getMessage().getString().equals(Component.translatable("gui.veiled.actions").getString()))
                        .map(AbstractWidget.class::cast).findFirst();
                    if (size[0] < 490) {
                        click(screen, selector.orElseThrow(() -> new AssertionError("Compact layout has no action selector")));
                        var modal = client.gui.screen();
                        if (modal == screen) throw new AssertionError("Compact action selector did not open");
                        net.methanium.veiled.client.ScreenBoundsTestAccess.assertBounds(modal, "Action widget outside viewport");
                        var choice = modal.children().stream().filter(AbstractWidget.class::isInstance)
                            .map(AbstractWidget.class::cast).filter(widget -> widget.active && widget.getY() >= 36
                                && widget.getY() < modal.height - 48)
                            .findFirst().orElseThrow();
                        click(modal, choice);
                        if (client.gui.screen() != screen) throw new AssertionError("Choosing an action did not return to the diagram");
                        net.methanium.veiled.client.ScreenBoundsTestAccess.assertBounds(screen, "Action widget outside viewport");
                        continue;
                    }
                    var action = screen.children().stream().filter(child -> child.getClass().getSimpleName().equals("ActionButton"))
                        .map(AbstractWidget.class::cast).filter(widget -> widget.active).findFirst().orElseThrow();
                    click(screen, action);
                    if (screen.children().stream().noneMatch(child -> child instanceof Button button
                            && button.getMessage().getString().equals(Component.translatable("gui.veiled.cancel").getString())))
                        throw new AssertionError("Ability selection did not expose context controls at " + screen.width + "x" + screen.height
                            + ", action " + action.active + "/" + action.visible + "@" + action.getX() + "," + action.getY() + ": "
                            + screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                                .map(widget -> widget.getMessage().getString() + "@" + widget.getX() + "," + widget.getY()).toList());
                    net.methanium.veiled.client.ScreenBoundsTestAccess.assertBounds(screen, "Action widget outside viewport");
                    var pager = screen.children().stream().filter(child -> child instanceof Button button
                        && List.of("‹", "›").contains(button.getMessage().getString()) && button.active)
                        .map(AbstractWidget.class::cast).findFirst();
                    if (size[1] == 240 && pager.isEmpty()) throw new AssertionError("Long action list has no pager");
                    pager.ifPresent(button -> click(screen, button));
                    net.methanium.veiled.client.ScreenBoundsTestAccess.assertBounds(screen, "Action widget outside viewport");
                }
                screen.resize(320, 110);
                net.methanium.veiled.client.ScreenBoundsTestAccess.assertBounds(screen, "Action widget outside viewport");
                var compact = screen.children().stream().filter(child -> child instanceof Button button
                    && button.getMessage().getString().equals(Component.translatable("gui.veiled.actions").getString()))
                    .map(AbstractWidget.class::cast).findFirst().orElseThrow(() -> new AssertionError("Missing compact selector at "
                        + screen.width + "x" + screen.height + ": " + screen.children().stream().filter(AbstractWidget.class::isInstance)
                            .map(AbstractWidget.class::cast).map(widget -> widget.getMessage().getString() + "@" + widget.getY()).toList()));
                click(screen, compact);
                if (client.gui.screen() == screen) throw new AssertionError("Compact selector did not open");
                net.methanium.veiled.client.ScreenBoundsTestAccess.assertBounds(client.gui.screen(), "Action widget outside viewport");
                client.gui.screen().onClose();
                ClientUiState.showPopup(Component.literal("old match popup"), 100);
                ClientUiState.showSplash(Component.literal("old match splash"), Component.empty(), 100);
                ClientGameState.update(view(client.player.getUUID()));
                if (ClientUiState.popupText() != null || ClientUiState.splashTitle() != null) throw new AssertionError("New match retained old notices");
                long firstError = ClientUiState.showError("test", Component.literal("operation"), Component.literal("retained error"), List.of());
                for (int tick = 0; tick < 1000; tick++) ClientUiState.tick(client);
                if (ClientUiState.lastError() == null) throw new AssertionError("Transient timeout acknowledged an error");
                long secondError = ClientUiState.showError("test", Component.literal("operation"), Component.literal("different cause"), List.of());
                if (ClientUiState.errorCount() != 2) throw new AssertionError("Same action replaced a distinct error");
                ClientUiState.dismissError(firstError);
                if (ClientUiState.lastError().id() != secondError) throw new AssertionError("Dismiss acknowledged the wrong error");
                firstError = ClientUiState.showError("test", Component.literal("operation"), Component.literal("retained error"), List.of());
                ClientUiState.dismissError(secondError);
                if (ClientUiState.lastError() == null || !ClientUiState.lastError().action().equals("test"))
                    throw new AssertionError("An unrelated rejection replaced an unacknowledged error");
                var next = view(client.player.getUUID());
                ClientUiState.acceptMatch(next.matchId());
                ClientUiState.showSplash(Component.literal("early presentation"), Component.empty(), 100);
                ClientGameState.update(next);
                if (ClientUiState.splashTitle() == null) throw new AssertionError("Initial player view dropped an early presentation packet");
                ClientUiState.clear(client);
                if (ClientUiState.lastError() != null) throw new AssertionError("Disconnect clearing retained an error");
                client.gui.setScreen(null);
                ClientGameState.clear();
            });
        } finally {
            context.runOnClient(client -> { ClientGameState.clear(); ClientUiState.clear(client); });
        }
    }

    private static PlayerGameView view(UUID self) {
        return view(self, MatchPhase.NIGHT_SELECTION);
    }

    private static PlayerGameView view(UUID self, MatchPhase phase) {
        var abilities = java.util.stream.IntStream.range(0, 40).mapToObj(i -> new AbilityView(UUID.randomUUID(), "test" + i,
            "role.veiled.chef.name", "role.veiled.chef.ability", "test", 1, TargetSpec.playerList(1, 2, true, true),
            null, ChoiceRequirement.OPTIONAL, NightDecisionState.NOT_APPLICABLE, false, true, true)).toList();
        return new PlayerGameView(UUID.randomUUID(), self, phase, 1, 100,
            ClientBookReferenceState.view().roles().getFirst(), List.of(), true, false, 1, abilities, List.of(), List.of(),
            List.of(), List.of(), List.of(), new RosterConfigurationView(1, 0, 0, 0), null,
            new NominationView(false, 0, TargetSpec.none(), List.of()), new TableLayoutView(1, 0),
            new MeetingPublicView(MeetingState.DISCUSSION, null, List.of(), 0, 0), PrivateVoteView.inactive(), null);
    }

    private static void checkCameraInput(net.minecraft.client.Minecraft client) {
        var previousStack = client.player.getMainHandItem();
        String attackBinding = client.options.keyAttack.saveString();
        var cameraId = UUID.randomUUID();
        var state = view(client.player.getUUID(), MatchPhase.FREE_DAY);
        var stack = new net.minecraft.world.item.ItemStack(net.methanium.veiled.item.VeiledItems.CAMERA);
        stack.set(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE, cameraId.toString());
        try {
            ClientGameState.update(state);
            client.player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, stack);
            CameraViewfinderState.configure(new net.methanium.veiled.network.payload.photography.OpenCameraPayload(
                state.matchId(), cameraId, 35, 100, 50, false, 20, true, true));
            client.options.keyUse.setDown(true);
            client.player.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
            client.options.keyAttack.setDown(true);
            KeyMapping.click(InputConstants.getKey(attackBinding));
            handleKeybinds(client);
            UUID request = pendingCameraRequest();
            if (request == null) throw new AssertionError("Aimed attack input did not reserve a photograph");
            KeyMapping.click(InputConstants.getKey(attackBinding));
            handleKeybinds(client);
            if (!request.equals(pendingCameraRequest())) throw new AssertionError("Pending exposure accepted another shutter press");
            ClientPhotographCapture.captureRejected(request);
            CameraViewfinderState.localCaptureFailed(request);
            handleKeybinds(client);
            if (pendingCameraRequest() != null) throw new AssertionError("Holding Attack repeated the shutter");

            client.options.keyAttack.setKey(InputConstants.getKey("key.keyboard.p"));
            KeyMapping.resetMapping();
            KeyMapping.click(InputConstants.getKey("key.keyboard.p"));
            handleKeybinds(client);
            request = pendingCameraRequest();
            if (request == null) throw new AssertionError("Rebound attack key did not operate the shutter");
            ClientPhotographCapture.captureRejected(request);
            CameraViewfinderState.localCaptureFailed(request);

            ClientGameState.clear();
            KeyMapping.click(InputConstants.getKey("key.keyboard.p"));
            handleKeybinds(client);
            if (pendingCameraRequest() != null) throw new AssertionError("Missing match context reserved an exposure");
        } finally {
            client.options.keyUse.setDown(false);
            client.options.keyAttack.setDown(false);
            client.options.keyAttack.setKey(InputConstants.getKey(attackBinding));
            KeyMapping.resetMapping();
            client.player.stopUsingItem();
            client.player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, previousStack);
            ClientPhotographCapture.clearPending();
            CameraViewfinderState.clear();
            ClientGameState.clear();
        }
    }

    private static void handleKeybinds(net.minecraft.client.Minecraft client) {
        try {
            var method = net.minecraft.client.Minecraft.class.getDeclaredMethod("handleKeybinds");
            method.setAccessible(true);
            method.invoke(client);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static UUID pendingCameraRequest() {
        try {
            var field = CameraViewfinderState.class.getDeclaredField("pendingRequestId");
            field.setAccessible(true);
            return (UUID) field.get(null);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static void click(Screen screen, AbstractWidget widget) {
        screen.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(widget.getX() + widget.getWidth() / 2.0,
            widget.getY() + widget.getHeight() / 2.0,
            new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
    }


}
