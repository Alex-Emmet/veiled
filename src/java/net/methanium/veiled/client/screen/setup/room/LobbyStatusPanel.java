package net.methanium.veiled.client.screen.setup.room;

import java.util.EnumMap;
import java.util.Locale;
import net.methanium.veiled.client.session.ClientLobbyTutorialState;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialActionPayload.Action;
import java.util.function.Consumer;
import net.methanium.veiled.client.screen.widgets.VerticalScrollState;
import net.methanium.veiled.client.setup.ClientLobbyActions;
import net.methanium.veiled.client.setup.ClientSetupDelivery;
import net.methanium.veiled.network.view.setup.room.LobbyActionToken;
import net.methanium.veiled.network.view.setup.room.LobbyAdminAction;
import net.methanium.veiled.network.view.setup.room.RoomView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.network.chat.Component;

final class LobbyStatusPanel {
    private final VerticalScrollState scroll;
    private final Minecraft client;
    private final MultiLineTextWidget details;
    private final Button setup;
    private final Button resend;
    private final Button releaseBrowser;
    private final EnumMap<Action, Button> tutorialActions = new EnumMap<>(Action.class);
    private final EnumMap<LobbyAdminAction, Button> actions = new EnumMap<>(LobbyAdminAction.class);
    private final int left;
    private final int top;
    private final int width;
    private final int height;
    private LobbyActionToken displayedToken;
    private int contentHeight;

    LobbyStatusPanel(Minecraft client, VerticalScrollState scroll, Consumer<AbstractWidget> add, int left, int top, int width, int height, Runnable browseReleases) {
        this.client = client;
        this.scroll = scroll;
        this.left = left;
        this.top = top;
        this.width = width;
        this.height = height;
        details = new MultiLineTextWidget(left, top, Component.empty(), client.font).setMaxWidth(width);


        setup = addButton(add, Component.translatable("lobby.veiled.open_setup"), () ->
            ClientSetupDelivery.open(client, ClientSetupDelivery.Destination.DASHBOARD, 0));
        for (var action : LobbyAdminAction.values()) {
            actions.put(action, addButton(add, LobbyStatusPresenter.action(action), () -> {
                if (displayedToken != null) ClientLobbyActions.request(action, displayedToken);
            }));
        }
        for (var action : Action.values()) {
            tutorialActions.put(action, addButton(add,
                Component.translatable("veiled.tutorial.action." + action.name().toLowerCase(Locale.ROOT)),
                () -> ClientLobbyTutorialState.request(action)));
        }
        releaseBrowser = addButton(add, Component.translatable("lobby.veiled.browser.title"), browseReleases);
        resend = addButton(add, Component.translatable("lobby.veiled.action.resend"), ClientLobbyActions::retry);
    }

    private Button addButton(Consumer<AbstractWidget> add, Component label, Runnable run) {
        var button = Button.builder(label, ignored -> run.run()).bounds(left, top, width, 20).build();
        add.accept(button);
        return button;
    }

    void update(RoomView room) {
        var text = Component.empty();
        var status = room == null ? null : room.lobbyStatus().orElse(null);
        if (status == null) text.append(Component.translatable("lobby.veiled.destination.unavailable"));
        else {
            var player = client.player == null ? null : client.player.getUUID();
            for (var line : LobbyStatusPresenter.details(room, player, ClientLobbyActions.pending(), ClientLobbyActions.feedback())) {
                if (!text.getSiblings().isEmpty()) text.append("\n\n");
                text.append(line);
            }
        }
        details.setMessage(text);

        var admin = status == null ? null : status.administration().orElse(null);
        releaseBrowser.active = admin != null;
        displayedToken = admin == null ? null : admin.actionToken().orElse(null);
        var tutorialStatus = ClientLobbyTutorialState.status();
        var allowed = ClientLobbyTutorialState.availableActions(tutorialStatus);
        tutorialActions.forEach((action, button) -> button.active = status != null && allowed.contains(action));
        setup.active = room != null && room.capabilities().editSetup();
        resend.active = admin != null && ClientLobbyActions.pending();
        actions.forEach((action, button) -> button.active = admin != null && admin.actions().contains(action) && !resend.active);
        layout();
    }

    boolean scroll(double amount) {
        if (!scroll.scroll(amount, contentHeight, height)) return false;
        layout();
        return true;
    }

    Button releaseBrowserButton() { return releaseBrowser; }

    MultiLineTextWidget details() { return details; }

    void extract(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.enableScissor(left, top, left + width, top + height);
        details.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.disableScissor();
    }

    private void layout() {
        int y = details.getHeight() + 8;
        setup.setY(y);
        if (setup.active) y += 24;
        releaseBrowser.setY(y);
        if (releaseBrowser.active) y += 24;
        for (var button : actions.values()) {
            button.setY(y);
            if (button.active) y += 24;
        }
        for (var button : tutorialActions.values()) {
            button.setY(y);
            if (button.active) y += 24;
        }
        resend.setY(y);
        if (resend.active) y += 24;
        contentHeight = y;
        scroll.clamp(contentHeight, height);
        details.setY(top - scroll.offset());
        place(setup);
        place(releaseBrowser);
        actions.values().forEach(this::place);
        tutorialActions.values().forEach(this::place);
        place(resend);
    }

    private void place(Button button) {
        int y = button.getY() + top - scroll.offset();
        button.setY(y);
        button.visible = button.active && y >= top && y + button.getHeight() <= top + height;
    }
}
