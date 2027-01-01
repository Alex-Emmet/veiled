package net.methanium.veiled.choice;

import net.methanium.veiled.game.participant.player.GamePlayer.RoleMutation;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.server.ObserverTestMatch;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.network.ClientGameplayOutbox;
import net.methanium.veiled.client.screen.diagram.DiagramGameTestAccess;
import net.methanium.veiled.client.screen.inventory.InventoryGameTestAccess;
import net.methanium.veiled.client.screen.inventory.VeiledScreen;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientVeiledInventory;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.choice.DeferredChoiceService;
import net.methanium.veiled.game.session.state.AcousticSessionFixture;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.payload.gameplay.action.AnswerPromptPayload;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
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
                    RoleMutation.initialize(session.player(instigator), new RoleInstance(session.content().role("imp")), null, List.of());
                    var moonchild = session.player(owner);
                    RoleMutation.initialize(moonchild, new RoleInstance(session.content().role("moonchild")), null, List.of());
                    RoleMutation.grant(moonchild, session.newAbilityInstance(moonchild, session.content().ability("moonchild_choice")));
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
                    // The only action is already open.
                    if (InventoryGameTestAccess.interaction((VeiledScreen) client.gui.screen()).active()) return;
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
                    clickButton(screen, "gui.veiled.confirm");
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

                var boundaryChoice = world.computeOnServer(server -> {
                    var session = match[0].session();
                    var choice = session.choices().pending().getFirst();
                    if (choice.state() != DeferredChoiceService.State.READY || choice.fallbackSelected() || !session.player(target).alive())
                        throw new AssertionError("The accepted choice was not held until its boundary");
                    session.choices().closeBoundary();
                    return choice;
                });
                world.waitFor(server -> {
                    var session = requireHealthyResolution(match[0]);
                    if (!session.resolution().stable()) return false;
                    if (boundaryChoice.state() != DeferredChoiceService.State.RESOLVED || session.player(target).alive())
                        throw new AssertionError("The accepted target did not resolve at its boundary");
                    var deaths = session.ledger().deaths().stream().filter(death -> death.victim().equals(target)).toList();
                    if (deaths.size() != 1 || deaths.getFirst().sources().stream()
                            .noneMatch(source -> owner.equals(source.actor()) && "moonchild_choice".equals(source.abilityId())))
                        throw new AssertionError("The accepted choice did not cause exactly one target death");
                    return true;
                });
                context.waitFor(client -> ClientGameState.view().prompts().isEmpty());
            } finally {
                world.runOnServer(server -> {
                    if (match[0] == null) return;
                    match[0].session().views().sessionEnded(owner);
                    match[0].close();
                });
            }

            context.waitFor(client -> ClientGameState.view() == null);
            verifyConcurrentNightChoices(context, world);
        }
    }

    private static void verifyConcurrentNightChoices(ClientGameTestContext context, TestDedicatedServerContext world) {
        UUID moonchild = context.computeOnClient(client -> client.player.getUUID());
        UUID ravenkeeper = UUID.randomUUID();
        UUID shabaloth = UUID.randomUUID();
        UUID klutz = UUID.randomUUID();
        UUID bystander = UUID.randomUUID();
        UUID chef = UUID.randomUUID();
        UUID slayer = UUID.randomUUID();
        var players = List.of(moonchild, ravenkeeper, shabaloth, klutz, bystander, chef, slayer);
        var roster = new RosterConfiguration(new RosterCounts(4, 2, 0, 1),
            Set.of("moonchild", "ravenkeeper", "shabaloth", "klutz", "soldier", "chef", "slayer",
                "empath", "monk"));
        var match = new ObserverTestMatch[1];
        try {
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayer(moonchild);
                var spawn = new PositionRegion(player.getX(), player.getY(), player.getZ(), 0, 0, 1);
                match[0] = new ObserverTestMatch(ServerRuntime.get(server), player.level(), spawn, players, roster);
                var session = match[0].session();
                assign(session, moonchild, "moonchild");
                assign(session, ravenkeeper, "ravenkeeper");
                assign(session, shabaloth, "shabaloth");
                assign(session, klutz, "klutz");
                assign(session, chef, "chef");
                assign(session, slayer, "slayer");
                AcousticSessionFixture.phase(session, MatchPhase.NIGHT_SELECTION);
            });
            world.waitFor(server -> {
                var session = requireHealthyResolution(match[0]);
                return session.phase() == MatchPhase.NIGHT_SELECTION && session.resolution().stable();
            });
            world.runOnServer(server -> {
                var session = match[0].session();
                var kill = session.player(shabaloth).abilities().stream()
                    .filter(ability -> ability.definition().id().equals("shabaloth_kill")).findFirst().orElseThrow();
                session.selectAbility(shabaloth, kill.instanceId(), new AbilityTarget.PlayerListTarget(List.of(moonchild, ravenkeeper)));
                session.forceCloseNightSelection();
                session.views().resynchronize(moonchild);
            });
            var firstHandle = new UUID[1];
            context.waitFor(client -> {
                var view = ClientGameState.view();
                if (view == null || view.phase() != MatchPhase.NIGHT_RESOLUTION) return false;
                for (var prompt : view.prompts()) {
                    if (!prompt.canAnswer() || !"moonchild_choice".equals(prompt.abilityId())) continue;
                    if (prompt.progress().inputDeadline() != null || ClientUiState.promptRemainingTicks(prompt.promptId()) != -1)
                        throw new AssertionError("Moonchild was offered a late-night countdown");
                    firstHandle[0] = prompt.promptId();
                    VeiledClientActions.answerPrompt(prompt.promptId(), new AbilityTarget.PlayerTarget(klutz));
                    return true;
                }
                return false;
            });
            UUID first = firstHandle[0];
            world.runOnServer(server -> {
                var session = match[0].session();
                var views = new PlayerViewService();
                var ordinary = views.build(session, ravenkeeper).prompts().getFirst();
                if (!ordinary.canAnswer() || ordinary.progress() != null || !views.build(session, bystander).prompts().isEmpty())
                    throw new AssertionError("Night input or deadline was projected to the wrong participant");
            });

            context.waitFor(client -> ClientGameState.view().prompts().stream().anyMatch(prompt ->
                first.equals(prompt.promptId()) && prompt.progress().state() == ChoiceViewState.ACCEPTED));
            var accepted = context.computeOnClient(client -> ClientGameState.view().prompts().getFirst());
            var clientError = context.computeOnClient(client -> ClientUiState.lastError());
            world.runOnServer(server -> {
                var session = match[0].session();
                var choice = session.choices().pending().getFirst();
                if (choice.fallbackSelected())
                    throw new AssertionError("Moonchild reply was recovered instead of accepted at tick "
                        + session.currentTick() + ", with " + choice.timing().inputClose() + " and client error " + clientError);
                session.views().resynchronize(moonchild);
            });
            context.waitFor(client -> ClientGameState.view().prompts().stream()
                .anyMatch(prompt -> first.equals(prompt.promptId()) && prompt != accepted));
            context.runOnClient(client -> {
                var prompt = ClientGameState.view().prompts().getFirst();
                long remaining = ClientUiState.promptRemainingTicks(first);
                if (prompt.canAnswer() || remaining != -1 || !prompt.progress().acceptedTarget().players().equals(List.of(klutz)))
                    throw new AssertionError("Resync did not preserve accepted input for " + klutz + " without its countdown. Prompt "
                        + prompt + ", remaining ticks " + remaining);
            });

            world.runOnServer(server -> {
                var session = match[0].session();
                var ordinary = session.prompts().pending().stream().findFirst().orElseThrow();
                session.answerPrompt(ravenkeeper, ordinary.promptId(), new AbilityTarget.PlayerTarget(bystander));
            });
            world.waitFor(server -> {
                var session = requireHealthyResolution(match[0]);
                return session.choices().pending().stream().anyMatch(choice ->
                    choice.owner().equals(klutz) && session.choices().canAnswer(klutz, choice.id(), session.currentTick()));
            });
            world.runOnServer(server -> {
                var session = match[0].session();
                var later = new PlayerViewService().build(session, klutz).prompts().getFirst();
                if (session.phase() != MatchPhase.NIGHT_RESOLUTION || later.promptId().equals(first)
                        || !later.canAnswer() || later.progress().inputDeadline() != null)
                    throw new AssertionError("Chained death did not open a fresh private response window");
            });
            context.waitFor(client -> ClientGameState.view().prompts().isEmpty());
            var precedingError = context.computeOnClient(client -> ClientUiState.lastError());
            context.runOnClient(client -> ClientGameplayOutbox.submit(AnswerPromptPayload.CODEC, view -> true,
                header -> new AnswerPromptPayload(header, header.matchId(), first, false, AbilityTargetData.player(bystander))));
            context.waitFor(client -> {
                var error = ClientUiState.lastError();
                return error != null && error != precedingError && "answer_prompt".equals(error.action());
            });
        } finally {
            world.runOnServer(server -> {
                if (match[0] == null) return;
                match[0].session().views().sessionEnded(moonchild);
                match[0].close();
            });
        }
    }

    private static GameSession requireHealthyResolution(ObserverTestMatch match) {
        var session = match.session();
        var failure = session.resolution().failure();
        if (failure != null) throw new AssertionError(failure);
        return session;
    }

    private static void assign(GameSession session, UUID id, String roleId) {
        var player = session.player(id);
        RoleMutation.initialize(player, new RoleInstance(session.content().role(roleId)), player.teamOverride(), List.of());
        RoleMutation.refreshApparentAbilities(player, List.of());
        for (var abilityId : player.role().definition().abilityIds())
            RoleMutation.grant(player, session.newAbilityInstance(player, session.content().ability(abilityId)));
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
