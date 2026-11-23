package net.methanium.veiled.choice;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.server.ObserverTestMatch;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.client.screen.diagram.DiagramGameTestAccess;
import net.methanium.veiled.client.screen.inventory.InventoryGameTestAccess;
import net.methanium.veiled.client.screen.inventory.VeiledScreen;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientVeiledInventory;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.mechanics.choice.DeferredChoiceService;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.contents.TranslatableContents;

@SuppressWarnings("UnstableApiUsage")
public final class MoonchildChoiceClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().createServer(TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            context.waitFor(client -> client.player != null && client.gui.screen() == null
                && net.methanium.veiled.client.network.ClientGameplayOutbox.nonce() != null);
            UUID owner = context.computeOnClient(client -> client.player.getUUID());
            UUID target = UUID.randomUUID();
            UUID instigator = UUID.randomUUID();
            var players = List.of(owner, target, instigator, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
            var match = new ObserverTestMatch[1];
            try {
                world.runOnServer(server -> {
                    var player = server.getPlayerList().getPlayer(owner);
                    var spawn = new PositionRegion(player.getX(), player.getY(), player.getZ(), 0, 0, 1);
                    match[0] = new ObserverTestMatch(ServerRuntime.get(server), player.level(), spawn, players);
                    var session = match[0].session();
                    session.player(instigator).setRole(new RoleInstance(session.content().role("imp")));
                    var moonchild = session.player(owner);
                    moonchild.setRole(new RoleInstance(session.content().role("moonchild")));
                    moonchild.abilities().add(session.newAbilityInstance(moonchild, session.content().ability("moonchild_choice")));
                    session.executePlayer(owner);
                    session.views().resynchronize(owner);
                });
                context.waitFor(client -> ClientGameState.view() != null && ClientGameState.view().prompts().stream()
                    .anyMatch(prompt -> prompt.canAnswer() && prompt.abilityId().equals("moonchild_choice")));
                UUID handle = context.computeOnClient(client -> ClientGameState.view().prompts().getFirst().promptId());
                world.runOnServer(server -> {
                    if (handle.equals(match[0].session().choices().pending().getFirst().id()))
                        throw new AssertionError("Choice handle leaked its domain identity");
                });

                context.runOnClient(client -> {
                    if (!ClientVeiledInventory.request(client)) throw new AssertionError("Participant inventory request was rejected");
                });
                context.waitFor(client -> client.gui.screen() instanceof VeiledScreen);
                context.runOnClient(client -> {
                    if (button(client.gui.screen(), "ability.veiled.moonchild_choice.name") == null)
                        clickButton(client.gui.screen(), "gui.veiled.actions");
                    clickButton(client.gui.screen(), "ability.veiled.moonchild_choice.name");
                });
                context.waitTick();
                context.runOnClient(client -> {
                    var screen = (VeiledScreen) client.gui.screen();
                    var view = ClientGameState.view();
                    int seat = view.players().stream().filter(player -> player.id().equals(target)).findFirst().orElseThrow().seatIndex();
                    var table = view.tableLayout();
                    var point = DiagramGameTestAccess.seatCenter(InventoryGameTestAccess.diagram(screen),
                        table.seatCount(), table.executionSlotCount(), seat);
                    if (!screen.mouseClicked(click(point[0], point[1]), false))
                        throw new AssertionError("Target click did not reach the player diagram");
                });
                context.waitFor(client -> ClientGameState.view().prompts().stream()
                    .anyMatch(prompt -> prompt.progress() != null && prompt.progress().state() == ChoiceViewState.ACCEPTED));
                verifyAccepted(context, handle, target);
                var accepted = context.computeOnClient(client -> ClientGameState.view().prompts().getFirst());
                world.runOnServer(server -> match[0].session().views().resynchronize(owner));
                context.waitFor(client -> ClientGameState.view().prompts().stream()
                    .anyMatch(prompt -> handle.equals(prompt.promptId()) && prompt != accepted));
                verifyAccepted(context, handle, target);
                context.takeScreenshot("moonchild-choice-accepted");

                world.runOnServer(server -> {
                    var session = match[0].session();
                    var choice = session.choices().pending().getFirst();
                    session.choices().closeBoundary();
                    session.resolution().pump();
                    if (choice.state() != DeferredChoiceService.State.RESOLVED || session.player(target).alive())
                        throw new AssertionError("The accepted target did not resolve at its boundary");
                    session.views().publishAll();
                });
                context.waitFor(client -> ClientGameState.view().prompts().isEmpty());
            } finally {
                world.runOnServer(server -> {
                    if (match[0] == null) return;
                    match[0].session().views().sessionEnded(owner);
                    match[0].close();
                });
            }
        }
    }

    private static void verifyAccepted(ClientGameTestContext context, UUID handle, UUID target) {
        context.waitFor(client -> client.gui.screen() instanceof VeiledScreen screen
            && InventoryGameTestAccess.interaction(screen).readOnly());
        context.runOnClient(client -> {
            var screen = (VeiledScreen) client.gui.screen();
            var prompt = ClientGameState.view().prompts().getFirst();
            var diagram = InventoryGameTestAccess.interaction(screen);
            if (!handle.equals(prompt.promptId()) || prompt.canAnswer() || !diagram.active() || !diagram.readOnly()
                    || !diagram.selectedPlayers().equals(java.util.Set.of(target))
                    || !prompt.progress().acceptedTarget().players().equals(List.of(target)))
                throw new AssertionError("Accepted target did not remain visible and read-only. Prompt "
                    + prompt + ", diagram " + diagram);
        });
    }

    private static Button button(Screen screen, String key) {
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(button -> button.getMessage().getContents() instanceof TranslatableContents text && text.getKey().equals(key))
            .findFirst().orElse(null);
    }

    private static void clickButton(Screen screen, String key) {
        var button = button(screen, key);
        if (button == null || !screen.mouseClicked(click(button.getX() + button.getWidth() / 2d,
                button.getY() + button.getHeight() / 2d), false))
            throw new AssertionError("Could not activate " + key);
    }

    private static MouseButtonEvent click(double x, double y) {
        return new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
    }
}
