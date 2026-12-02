package net.methanium.veiled.client.hosting;

import net.methanium.veiled.client.setup.*;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.network.view.setup.room.WaitingMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

public final class HostInvitePanel {
    private static final int PAD = 4, GAP = 4, CONTROL_HEIGHT = 20, TEXT_PAD = 6;
    public static final int COMPACT_HEIGHT = CONTROL_HEIGHT + PAD * 2;
    private final HostController host;
    private final Supplier<HostController.InviteView> snapshots;
    private final BooleanSupplier authority;
    private final Consumer<String> clipboard;
    private final Supplier<String> error;
    private HostController.InviteView view;
    private JoinCode copied;
    private Button details, copy;
    private Plan plan;
    private int x, y, width, budget;
    private boolean detailsPinned;

    private record Plan(int height, boolean compact, UiRect details, UiRect copy,
                        UiRect code, int statusY, float scale, List<FormattedCharSequence> status) {}

    public HostInvitePanel(HostController host) {
        this.host = Objects.requireNonNull(host);
        snapshots = host::inviteView;
        authority = () -> currentLocalOwner() == host;
        clipboard = value -> Minecraft.getInstance().keyboardHandler.setClipboard(value);
        error = host::error;
        view = snapshots.get();
    }

    HostInvitePanel(Supplier<HostController.InviteView> snapshots, BooleanSupplier authority,
                    Consumer<String> clipboard, Supplier<String> error) {
        host = null;
        this.snapshots = snapshots;
        this.authority = authority;
        this.clipboard = clipboard;
        this.error = error;
        view = snapshots.get();
    }

    private static HostController currentLocalOwner() {
        var client = Minecraft.getInstance();
        var room = ClientRoomState.view();
        var host = PrivateHosting.host();
        if (room == null || room.mode() != WaitingMode.PRIVATE_ROOM
                || !room.capabilities().manageSharing() || host == null
                || host.state() != HostController.State.RUNNING
                || !host.ownsCurrentClientSession()) return null;
        var server = host.server();
        var context = host.context();
        if (server == null || context == null || client.player == null
                || client.getSingleplayerServer() != server
                || net.methanium.veiled.server.hosting.HostedServerContexts.get(server) != context
                || !client.player.getUUID().equals(context.owner())) return null;
        var manager = net.methanium.veiled.server.ServerRuntime.find(server);
        if (manager == null || !room.roomEpoch().equals(manager.roomEpoch())) return null;
        return host;
    }

    public static boolean isLocalOwner(HostController host) { return currentLocalOwner() == host && host != null; }

    public static HostInvitePanel forLocalOwner(HostInvitePanel previous) {
        var host = currentLocalOwner();
        return host == null ? null : previous != null && previous.host == host
                ? previous : new HostInvitePanel(host);
    }

    // A height above the budget asks the parent to reflow before installing widgets.
    public int measure(Font font, int width, int maxHeight) {
        int minimumWidth = PAD * 2 + GAP + 2 * (TEXT_PAD * 2 + font.width("…"));
        if (width < minimumWidth) throw new IllegalArgumentException("Invite row needs more width");
        view = snapshots.get();
        this.width = width;
        budget = Math.max(0, maxHeight);
        plan = choose(font, view, 0, 0, width, budget);
        return plan.height();
    }

    public void init(Font font, int x, int y, Consumer<Button> register) {
        if (plan == null || plan.height() > budget) throw new IllegalStateException("Reflow the invite panel first");
        this.x = x;
        this.y = y;
        plan = layout(font, view, x, y, width, plan.compact());
        details = new PanelButton(plan.details(), () -> {
            if (authority.getAsBoolean()) detailsPinned = !detailsPinned;
        }, this::detailText, () -> detailsPinned);
        copy = new PanelButton(plan.copy(), () -> {
            if (!authority.getAsBoolean()) return;
            var current = snapshots.get();
            if (!current.copyable()) return;
            var code = current.code();
            clipboard.accept(code.value());
            copied = code;
            view = current;
            refreshButtons(font);
        }, () -> Component.translatable("screen.veiled.host.copy_code").append(". ").append(detailText()), () -> false);
        register.accept(details);
        register.accept(copy);
        refreshButtons(font);
    }

    public boolean tick(Font font) {
        var next = snapshots.get();
        var nextPlan = choose(font, next, x, y, width, budget);
        view = next;
        if (plan == null || nextPlan.height() != plan.height()) return true;
        plan = nextPlan;
        place(details, plan.details());
        place(copy, plan.copy());
        refreshButtons(font);
        return false;
    }

    private static void place(Button button, UiRect bounds) {
        button.setPosition(bounds.left(), bounds.top());
        button.setWidth(bounds.width());
    }

    private void refreshButtons(Font font) {
        boolean owner = authority.getAsBoolean();
        details.active = owner;
        copy.active = owner && view.copyable();
        int textWidth = Math.max(0, plan.details().width() - TEXT_PAD * 2);
        details.setMessage(Component.literal(plan.compact() ? compactLabel(font, view, textWidth)
                : ellipsis(font, Component.translatable("hosting.veiled.invite.title").getString(), textWidth)));
        var label = Component.translatable(view.copyable() && Objects.equals(copied, view.code())
                ? "hosting.veiled.invite.copied" : "screen.veiled.host.copy_code");
        copy.setMessage(Component.literal(ellipsis(font, label.getString(), Math.max(0, plan.copy().width() - TEXT_PAD * 2))));
    }

    private Component detailText() {
        var text = (view.copyable() ? Component.translatable("hosting.veiled.invite.code_value", view.code().value())
                : Component.translatable("hosting.veiled.invite.no_code")).append("\n").append(status(view));
        var currentError = error.get();
        if (currentError != null) text.append("\n").append(Component.translatable(currentError));
        return text.append("\n").append(Component.translatable("hosting.veiled.invite.details_hint"));
    }

    public void extract(GuiGraphicsExtractor g, Font font) {
        if (plan == null) return;
        g.fill(x, y, x + width, y + plan.height(), 0xE0161B22);
        if (plan.compact()) return;
        var box = plan.code();
        String text = codeText(view).getString();
        if (font.width(text) * plan.scale() > box.width()) text = "…";
        float drawX = box.left() + (box.width() - font.width(text) * plan.scale()) / 2;
        g.pose().pushMatrix();
        try {
            g.pose().translate(drawX, (float) box.top());
            g.pose().scale(plan.scale(), plan.scale());
            g.text(font, text, 0, 0, 0xFFFFFFFF, false);
        } finally { g.pose().popMatrix(); }
        int lineY = plan.statusY();
        for (var line : plan.status()) {
            g.text(font, line, x + PAD, lineY, 0xFFCCCCCC, false);
            lineY += font.lineHeight + 1;
        }
    }

    private static Plan choose(Font font, HostController.InviteView view, int x, int y, int width, int maxHeight) {
        return layout(font, view, x, y, width, true);
    }

    private static Plan layout(Font font, HostController.InviteView view, int x, int y, int width, boolean compact) {
        int available = Math.max(1, width - PAD * 2);
        int preferredCopyWidth = Math.max(font.width(Component.translatable("screen.veiled.host.copy_code")),
                font.width(Component.translatable("hosting.veiled.invite.copied"))) + TEXT_PAD * 2;
        int copyWidth = Math.min(preferredCopyWidth, Math.max(1, (available - GAP) / 2));
        int detailsWidth = Math.max(1, available - GAP - copyWidth);
        var details = new UiRect(x + PAD, y + PAD, x + PAD + detailsWidth, y + PAD + CONTROL_HEIGHT);
        var copy = new UiRect(details.right() + GAP, y + PAD, details.right() + GAP + copyWidth, y + PAD + CONTROL_HEIGHT);
        if (compact) return new Plan(COMPACT_HEIGHT, true, details, copy, null, 0, 1f, List.of());
        float scale = font.width(codeText(view)) * 2 <= available ? 2f : 1f;
        int codeY = details.bottom() + GAP;
        var code = new UiRect(x + PAD, codeY, x + PAD + available, codeY + (int) Math.ceil(font.lineHeight * scale));
        int statusY = code.bottom() + GAP;
        var lines = font.split(status(view), available);
        int height = statusY - y + lines.size() * (font.lineHeight + 1) + PAD;
        return new Plan(height, false, details, copy, code, statusY, scale, lines);
    }

    private static String compactLabel(Font font, HostController.InviteView view, int maxWidth) {
        if (!view.copyable()) return ellipsis(font, Component.translatable("hosting.veiled.invite.short."
                + view.codeState().name().toLowerCase(Locale.ROOT)).getString(), maxWidth);
        String code = view.code().value();
        String full = Component.translatable("hosting.veiled.invite.code_value", code).getString();
        if (font.width(full) <= maxWidth) return full;
        String suffix = ": " + code;
        int prefixWidth = maxWidth - font.width(suffix);
        if (prefixWidth >= font.width("…")) return ellipsis(font,
                Component.translatable("hosting.veiled.invite.title").getString(), prefixWidth) + suffix;
        return code;
    }

    private static String ellipsis(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        if (font.width("…") > maxWidth) return "";
        return font.plainSubstrByWidth(text, maxWidth - font.width("…")) + "…";
    }

    private static Component codeText(HostController.InviteView view) {
        return view.copyable() ? Component.literal(view.code().value()) : Component.translatable("hosting.veiled.invite.no_code");
    }

    private static Component status(HostController.InviteView view) {
        var destination = Component.translatable(view.codeState() == HostController.CodeState.UNCONFIRMED
                ? "hosting.veiled.controls" : "menu.veiled.join_friend");
        var text = Component.translatable("hosting.veiled.invite.state." + view.codeState().name().toLowerCase(Locale.ROOT), destination);
        if (view.locked()) text.append(" ").append(Component.translatable("hosting.veiled.invite.locked"));
        if (view.lanEnabled()) text.append(" ").append(Component.translatable("hosting.veiled.invite.lan_enabled"));
        if (view.mapListingUpdateFailed()) text.append(" ").append(Component.translatable("hosting.veiled.invite.map_update_failed"));
        return text;
    }

    static final class PanelButton extends Button.Plain {
        private final Supplier<Component> description;
        private final BooleanSupplier pinned;
        PanelButton(UiRect bounds, Runnable action, Supplier<Component> description, BooleanSupplier pinned) {
            super(bounds.left(), bounds.top(), bounds.width(), bounds.height(), Component.empty(),
                    ignored -> action.run(), ignored -> description.get().copy());
            this.description = description;
            this.pinned = pinned;
        }
        boolean showsDetails() { return isHoveredOrFocused() || pinned.getAsBoolean(); }
        Component description() { return description.get(); }
        @Override public void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
            var font = Minecraft.getInstance().font;
            int textWidth = font.width(getMessage());
            if (textWidth > getWidth() - TEXT_PAD * 2) {
                float scale = Math.max(1, getWidth() - TEXT_PAD * 2) / (float) textWidth;
                g.pose().pushMatrix();
                g.pose().translate(getX() + TEXT_PAD, getY() + (getHeight() - font.lineHeight * scale) / 2);
                g.pose().scale(scale, scale);
                g.text(font, getMessage(), 0, 0, active ? 0xFFFFFFFF : 0xFF909090, false);
                g.pose().popMatrix();
            } else super.extractContents(g, mouseX, mouseY, delta);
            if (showsDetails()) g.setTooltipForNextFrame(
                    Minecraft.getInstance().font, description.get(), getX(), getY() + getHeight());
        }
    }
}
