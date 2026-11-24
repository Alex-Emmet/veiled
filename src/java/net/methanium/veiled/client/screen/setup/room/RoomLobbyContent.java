package net.methanium.veiled.client.screen.setup.room;

import java.util.Locale;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.screen.cartography.viewer.PublishedCartographyScreen;
import net.methanium.veiled.client.screen.RoomScreenAccess;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.settings.GameSettingText;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ClientSetupOperations;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.network.payload.setup.room.SetLobbyParticipantStatePayload;
import net.methanium.veiled.network.codec.setup.RoomProtocolLimits;
import net.methanium.veiled.network.view.setup.room.RoomView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

record RoomLobbyContent(PrivateRoomScreen screen, UiRect body, Consumer<AbstractWidget> add) {
    int mount(RoomView room, boolean map, boolean presets, int scrollOffset) {
        var capabilities = room.capabilities();
        var model = SetupDashboardModel.get();
        var minecraft = Minecraft.getInstance();
        var font = minecraft.font;
        int y = body.top() + 4 - scrollOffset, x = body.left() + 8, w = Math.max(1, body.width() - 16);
        int initial = y;
        if (presets) {
            bodyButton(Component.translatable("screen.veiled.dashboard.players"), x, y, w,
                screen::showLobby); y += 24;
            bodyButton(Component.translatable("screen.veiled.room.undo_preset"), x, y, w, model::undoPreset).active = model.canUndoPreset(); y += 24;
            var snapshot = ClientSetupSnapshotState.available();
            if (snapshot != null) for (var preset : snapshot.matchPresets()) {
                var button = bodyButton(Component.literal(preset.id()), x, y, w, () -> ClientSetupOperations.send(
                    new net.methanium.veiled.network.payload.setup.snapshot.ApplyMatchPresetPayload(preset.id())));
                button.active = capabilities.editSetup() && preset.applicable() && !model.busy();
                var description = Component.translatable("screen.veiled.setup.match_preset_help");
                for (var difference : preset.changes()) description.append("\n")
                    .append(Component.translatable("setting.veiled." + GameSettingText.snakeCase(difference.settingId())))
                    .append(": " + difference.currentValue() + " → " + difference.proposedValue());
                if (!preset.applicable()) description.append("\n").append(Component.translatable(preset.errorKey()));
                button.setTooltip(Tooltip.create(description));
                y += 24;
            }
        } else if (!map) {
            if (!room.startStatus().issues().isEmpty()) {
                for (var issue : room.startStatus().issues()) {
                    var message = net.methanium.veiled.client.screen.setup.dashboard.MatchSetupIssueText.message(issue);
                    int lineHeight = font.split(message, Math.max(1, w)).size() * (font.lineHeight + 2) + 4;
                    var line = new MultiLineTextWidget(x, y, message, font).setMaxWidth(Math.max(1, w));
                    line.visible = y >= body.top() && y + lineHeight <= body.bottom();
                    add.accept(line);
                    y += lineHeight;
                }
            }
            var own = minecraft.player == null ? null : room.player(minecraft.player.getUUID());
            if (own != null && !capabilities.manageSharing()) {
                var ready = bodyButton(Component.translatable(ClientRoomState.readyPending() ? "screen.veiled.room.retry_ready" : own.readiness() == net.methanium.veiled.network.view.setup.room.ReadyState.READY ? "screen.veiled.room.not_ready" : "screen.veiled.room.ready"), x, y, w, () -> ClientRoomState.setReady(own.readiness() != net.methanium.veiled.network.view.setup.room.ReadyState.READY));
                screen.readyControl(ready);
                ready.active = own.maySetReady();
                if (!ready.active) ready.setTooltip(Tooltip.create(Component.translatable(
                    "screen.veiled.room.readiness." + RoomPlayerStatus.from(own, room.stage(), room.mode()).readiness())));
                y += 24;
            }
            int lastOffset = RoomProtocolLimits.lastPageOffset(room.roster().size());
            if (lastOffset > 0) {
                int buttonWidth = w / 2;
                int current = screen.rosterOffset();
                bodyButton(Component.translatable("gui.veiled.previous"), x, y, buttonWidth, () ->
                    screen.moveRosterPage(-1)).active = current > 0;
                bodyButton(Component.translatable("gui.veiled.next"), x + buttonWidth, y, w - buttonWidth, () ->
                    screen.moveRosterPage(1)).active = current < lastOffset;
                y += 24;
            }
            for (var p : screen.rosterRows()) {
                var label = RoomPlayerRows.label(p, room.stage(), room.mode());
                int labelHeight = RoomPlayerRows.labelHeight(font, p, room.stage(), room.mode(), w);
                var playerRow = new MultiLineTextWidget(x + 4, y + 2, label, font).setMaxWidth(Math.max(1, w - 8));
                add.accept(playerRow);
                playerRow.visible = y >= body.top() && y + labelHeight <= body.bottom();
                y += labelHeight + 4;
                int choiceWidth = Math.max(1, w / 3);
                for (var choice : net.methanium.veiled.connection.JoinState.values()) {
                    int choiceX = x + choice.ordinal() * choiceWidth;
                    var button = bodyButton(Component.translatable("screen.veiled.room.participation." + choice.name().toLowerCase(Locale.ROOT)),
                        choiceX, y, choiceWidth, () -> {
                            var current = ClientRoomState.view();
                            if (current != null && current.capabilities().editSetup())
                                ClientPlayNetworking.send(new SetLobbyParticipantStatePayload(room.roomEpoch(), java.util.UUID.randomUUID(),
                                    room.preferenceRevision(), p.playerId(), choice));
                        });
                    button.active = capabilities.editSetup() && p.state() != choice;
                }
                y += 24;
            }
            var snapshot = ClientSetupSnapshotState.available();
            if (snapshot != null && !snapshot.matchSetup().issues().isEmpty()) {
                bodyButton(Component.translatable("screen.veiled.setup.issues"), x, y, w, () -> minecraft.gui.setScreen(RoomScreenAccess.issues(screen))); y += 24;
            }
            if (capabilities.editSetup()) {
                bodyButton(Component.translatable("screen.veiled.dashboard.presets"), x, y, w, screen::openPresets); y += 24;
            }
            bodyButton(Component.translatable("screen.veiled.room.book"), x, y, w, screen::showBook).active = capabilities.viewReferences(); y += 24;
        } else if (map) {
            bodyButton(Component.translatable("screen.veiled.dashboard.browse_cartography"), x, y, w,
                () -> minecraft.gui.setScreen(RoomNavigation.referenceChild(screen, new PublishedCartographyScreen(screen))));
            y += 24;
        }
        return y - initial;
    }
    private Button bodyButton(Component text, int x, int y, int width, Runnable action) {
        var button = Button.builder(text, ignored -> action.run()).bounds(x, y, width, 20).build();
        button.visible = y >= body.top() && y + button.getHeight() <= body.bottom();
        add.accept(button);
        return button;
    }
}
