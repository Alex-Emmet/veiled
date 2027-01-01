package net.methanium.veiled.client.screen.setup.room;

import java.util.Locale;
import net.methanium.veiled.client.hosting.HostController;
import net.methanium.veiled.client.hosting.PrivateHosting;
import net.methanium.veiled.client.hosting.admission.HostAccessModel;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

final class RoomInvitePage implements RoomBookPage {
    private final PrivateRoomScreen screen;
    private JoinCode copied;

    RoomInvitePage(PrivateRoomScreen screen) { this.screen = screen; }

    @Override public void build(BookUi ui, UiRect page) {
        var access = screen.access();
        var summary = access == null ? null : access.summary();
        boolean tight = page.height() < 205;
        int top = page.top() + (tight ? 0 : 2);
        if (summary == null) {
            code(ui, page, top, tight, null, Component.translatable("lobby.veiled.code.preparing"));
            return;
        }

        var host = access.host();
        var invite = host.inviteView();
        code(ui, page, top, tight, invite.code(), state(access, invite));
        int y = top + (tight ? 33 : 46);
        int half = (page.width() - 4) / 2, buttonHeight = tight ? 18 : 20;
        ui.button("copy", new UiRect(page.left(), y, page.left() + half, y + buttonHeight), invite.copyable() && invite.code().equals(copied)
            ? Component.translatable("hosting.veiled.invite.copied") : ui.label("screen.veiled.host.copy_code", half - 8, false),
            invite.copyable(), null, () -> {
                var current = host.inviteView();
                if (!current.copyable()) return;
                copied = current.code();
                Minecraft.getInstance().keyboardHandler.setClipboard(copied.value());
            });
        boolean retry = host.internetDisconnected() || invite.codeState() == HostController.CodeState.UNCONFIRMED;
        ui.button("new_code", new UiRect(page.right() - half, y, page.right(), y + buttonHeight), retry
            ? Component.translatable("lobby.veiled.code.retry") : ui.label("hosting.veiled.regenerate", half - 8, false), host.canReconnect() || host.canRegenerate(), null, () -> {
                if (host.canReconnect()) host.reconnectInternetSharing();
                else host.regenerate();
            });

        y += buttonHeight + (tight ? 4 : 7);
        ui.rule(page, y);
        y += tight ? 4 : 6;
        ui.text(page.left(), y, page.width(), BookUi.bold(Component.translatable("lobby.veiled.access.question")), BookUi.INK);
        y += 11;
        int line = tight ? 11 : 12;
        var settings = access.settings();
        for (var policy : AdmissionPolicy.values()) {
            String key = "hosting.veiled.policy." + policy.name().toLowerCase(Locale.ROOT);
            ui.tick("policy/" + policy.name(), row(page, y), Component.translatable(key), settings.admission() == policy, !host.changingAccess(),
                Component.translatable(key + ".description"), () -> access.change(settings.withAdmission(policy), summary.locked()));
            y += line;
        }
        y += tight ? 2 : 4;
        ui.tick("remember", row(page, y), Component.translatable("lobby.veiled.access.remember"), settings.rememberApproved(), !host.changingAccess(),
            Component.translatable("lobby.veiled.access.remember.description"),
            () -> access.change(settings.withRememberApproved(!settings.rememberApproved()), summary.locked()));
        y += line + (tight ? 0 : 1);
        ui.rule(page, y);
        y += tight ? 3 : 5;

        boolean relay = PrivateHosting.configuration().relayConfigured();
        ui.tick("online", row(page, y), ui.label("lobby.veiled.access.online", page.width() - 13, false), relay && settings.online(),
            relay && !host.changingAccess(), Component.translatable(relay ? "lobby.veiled.access.online.description" : "lobby.veiled.access.online.unconfigured"),
            () -> access.change(settings.withOnline(!settings.online()), summary.locked()));
        ui.tick("unverified", row(page, y + line), ui.label("lobby.veiled.access.unverified", page.width() - 13, false), settings.allowOfflineAccounts(),
            !host.changingAccess(), Component.translatable("lobby.veiled.access.unverified.description"),
            () -> access.change(settings.withOfflineAccounts(!settings.allowOfflineAccounts()), summary.locked()));
        ui.tick("door", row(page, y + line * 2), ui.label("lobby.veiled.access.door", page.width() - 13, false), summary.locked(), !host.changingAccess(),
            Component.translatable("lobby.veiled.access.door.description"), () -> access.change(settings, !summary.locked()));
        message(ui, page, y + line * 3 + 2, access, relay);

        var room = ClientRoomState.view();
        if (screen.duringMatch()) screen.stopLink(ui, page);
        net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(screen, "host.sharing", room.roomEpoch());
        if (!summary.requests().isEmpty())
            net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(screen, "host.admission", summary.session());
    }

    private static UiRect row(UiRect page, int y) { return new UiRect(page.left(), y - 1, page.right(), y + 10); }

    private static void code(BookUi ui, UiRect page, int top, boolean tight, JoinCode code, Component state) {
        ui.center(page, top, Component.translatable("hosting.veiled.invite.title"), BookUi.FADE);
        if (code == null) {
            var lines = ui.font().split(state, page.width());
            int y = top + (tight ? 11 : 16);
            for (int i = 0; i < Math.min(tight ? 2 : 3, lines.size()); i++) {
                var line = lines.get(i);
                int x = page.left() + (page.width() - ui.font().width(line)) / 2, lineY = y + i * 10;
                ui.paint((graphics, hovered) -> graphics.text(ui.font(), line, x, lineY, BookUi.INK, false));
            }
            return;
        }
        int scale = tight ? 3 : 4;
        float x = page.left() + (page.width() - (ui.font().width(code.value()) - 1) * scale) / 2f;
        int y = top + (tight ? 10 : 11);
        ui.paint((graphics, hovered) -> {
            graphics.pose().pushMatrix();
            graphics.pose().translate(x, y);
            graphics.pose().scale(scale, scale);
            graphics.text(ui.font(), code.value(), 0, 0, BookUi.INK, false);
            graphics.pose().popMatrix();
        });
    }

    private static Component state(HostAccessModel access, HostController.InviteView invite) {
        if (!PrivateHosting.configuration().relayConfigured()) return Component.translatable("lobby.veiled.access.online.unconfigured");
        return Component.translatable("lobby.veiled.code." + invite.codeState().name().toLowerCase(Locale.ROOT));
    }

    /** One reserved line below the choices: what went wrong, and how to retry it. */
    private static void message(BookUi ui, UiRect page, int y, HostAccessModel access, boolean relay) {
        if (y + 9 > page.bottom()) return;
        if (access.rememberingFailed()) {
            int right = ui.linkRight("retry_remember", page.right(), y, Component.translatable("lobby.veiled.code.retry"), BookUi.RED, access::retryRemembering);
            ui.text(page.left(), y, right - page.left() - 6, Component.translatable("hosting.veiled.decision.remember_failed"), BookUi.RED);
            return;
        }
        var host = access.host();
        String key = access.result() != null ? access.result() : host.accessError() != null ? host.accessError()
            : access.relayStatus() != null ? access.relayStatus()
            : !relay || host.internetDisconnected() ? null : host.error() != null ? host.error()
            : host.inviteView().mapListingUpdateFailed() ? "hosting.veiled.invite.map_update_failed" : null;
        if (key == null) return;
        String shown = ui.fit(Component.translatable(key), page.width());
        ui.text(page.left(), y, Component.literal(shown), BookUi.RED);
        ui.hint(new UiRect(page.left(), y, page.right(), y + 10), Component.translatable(key));
    }
}
