package net.methanium.veiled.client.hosting;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.methanium.veiled.client.hosting.admission.HostAccessModel;
import net.methanium.veiled.client.hosting.admission.HostAdmissionPresenter;
import net.methanium.veiled.client.screen.setup.room.RoomPage;
import net.methanium.veiled.client.screen.setup.room.RoomPageHost;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.screen.widgets.VerticalScrollState;
import net.methanium.veiled.server.hosting.HostedAdmissions;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

public class HostAccessPage implements RoomPage {
    private record Control(String id, AbstractWidget widget, int y) {}
    protected final HostAccessModel access;
    private final boolean requestsOnly;
    private final List<Control> controls = new ArrayList<>();
    private final VerticalScrollState scroll = new VerticalScrollState();
    private RoomPageHost pageHost;
    private HostAdmissionPresenter.Summary shown;
    private boolean shownRemember, shownDeciding;
    private String shownResult, shownRelayStatus;
    private int contentHeight;

    public HostAccessPage(HostAccessModel access) { this(access, false); }
    protected HostAccessPage(HostAccessModel access, boolean requestsOnly) {
        this.access = access;
        this.requestsOnly = requestsOnly;
    }
    @Override public void mount(RoomPageHost host) {
        this.pageHost = host;
        rebuild();
    }
    private void rebuild() {
        String focused = controls.stream().filter(control -> pageHost.screen().getFocused() == control.widget())
            .map(Control::id).findFirst().orElse(null);
        controls.forEach(control -> pageHost.remove().accept(control.widget()));
        controls.clear();
        shown = access.summary();
        shownRemember = access.rememberingFailed();
        shownDeciding = access.deciding();
        shownResult = access.result();
        shownRelayStatus = access.relayStatus();
        int y = requestsOnly ? 4 : shownRelayStatus == null ? 44 : 56;
        int x = pageHost.body().left() + 4, width = Math.max(1, pageHost.body().width() - 8);
        if (!requestsOnly && shown != null) {
            var controller = access.host();
            String key = controller.internetDisconnected() ? "hosting.veiled.reconnect_internet"
                : controller.inviteView().codeState() == HostController.CodeState.UNCONFIRMED
                    ? "hosting.veiled.invite.retry_code" : "hosting.veiled.regenerate";
            var regenerate = button("regenerate", Component.translatable(key), x, y, width, access::regenerate);
            regenerate.active = controller.canReconnect() || controller.canRegenerate();
            y += 24;
            button("lock", Component.translatable(shown.locked() ? "hosting.veiled.unlock" : "hosting.veiled.lock"),
                x, y, width, access::lock).active = access.relayControlsAvailable();
            y += 24;
        }
        if (shownRemember) {
            var retry = button("retry", Component.translatable("hosting.veiled.retry_remember"), x, y, width, access::retryRemembering);
            retry.active = !shownDeciding;
            y += 24;
        }
        if (shown != null) for (var request : shown.requests()) {
            var once = button(request.id() + "/once", Component.translatable("hosting.veiled.approve_once", request.name()), x, y, width,
                () -> access.decide(request.id(), HostedAdmissions.Decision.APPROVE_FOR_ROOM));
            once.active = access.canDecide(request.id(), HostedAdmissions.Decision.APPROVE_FOR_ROOM);
            var remember = button(request.id() + "/remember", Component.translatable("hosting.veiled.approve_remember"), x, y + 22, Math.max(1, width - 64),
                () -> access.decide(request.id(), HostedAdmissions.Decision.APPROVE_AND_REMEMBER));
            remember.active = access.canDecide(request.id(), HostedAdmissions.Decision.APPROVE_AND_REMEMBER);
            var reject = button(request.id() + "/reject", Component.translatable("hosting.veiled.reject"), x + Math.max(0, width - 60), y + 22, Math.min(60, width),
                () -> access.decide(request.id(), HostedAdmissions.Decision.REJECT));
            reject.active = access.canDecide(request.id(), HostedAdmissions.Decision.REJECT);
            y += 48;
        }
        contentHeight = y + (shownResult == null ? 0 : 24);
        scroll.clamp(contentHeight, pageHost.body().height());
        position();
        if (focused != null) controls.stream().filter(control -> focused.equals(control.id()) && control.widget().visible)
            .findFirst().ifPresent(control -> pageHost.screen().setFocused(control.widget()));
    }
    private Button button(String id, Component text, int x, int y, int width, Runnable action) {
        var button = Button.builder(text, ignored -> action.run()).bounds(x, y, width, 20).build();
        controls.add(new Control(id, button, y));
        pageHost.add().accept(button);
        return button;
    }
    private void position() {
        for (var control : controls) pageHost.position(control.widget(), control.y() - scroll.offset());
    }
    @Override public void refresh() {
        if (pageHost == null) return;
        if (!java.util.Objects.equals(shown, access.summary()) || shownRemember != access.rememberingFailed()
                || shownDeciding != access.deciding() || !java.util.Objects.equals(shownResult, access.result())
                || !java.util.Objects.equals(shownRelayStatus, access.relayStatus())) rebuild();
        else if (!requestsOnly && shown != null && !controls.isEmpty()) {
            var button = (Button) controls.getFirst().widget();
            var host = access.host();
            button.active = host.canReconnect() || host.canRegenerate();
            button.setMessage(Component.translatable(host.internetDisconnected() ? "hosting.veiled.reconnect_internet"
                : host.inviteView().codeState() == HostController.CodeState.UNCONFIRMED
                    ? "hosting.veiled.invite.retry_code" : "hosting.veiled.regenerate"));
        }
    }
    @Override public void tick() { refresh(); }
    @Override public boolean scroll(double amount) {
        if (!scroll.scroll(amount, contentHeight, pageHost.body().height())) return false;
        position();
        return true;
    }
    @Override public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (pageHost == null) return;
        var font = Minecraft.getInstance().font;
        graphics.enableScissor(pageHost.body().left(), pageHost.body().top(), pageHost.body().right(), pageHost.body().bottom());
        if (!requestsOnly && shown != null && access.host().context() != null) {
            var context = access.host().context();
            int y = pageHost.body().top() + 4 - scroll.offset();
            var sharing = Component.translatable("hosting.veiled.sharing." + context.sharingMode().name().toLowerCase(Locale.ROOT));
            var policy = Component.translatable("hosting.veiled.policy." + context.admissionPolicy().name().toLowerCase(Locale.ROOT));
            graphics.text(font, Component.translatable("hosting.veiled.access.sharing", sharing), pageHost.body().left() + 4, y, 0xFFFFFFFF, false);
            graphics.text(font, Component.translatable("hosting.veiled.access.admission", policy), pageHost.body().left() + 4, y + 12, 0xFFFFFFFF, false);
            graphics.text(font, Component.translatable("hosting.veiled.access.offline", Component.translatable(context.launch().allowOfflineAccounts() ? "gui.yes" : "gui.no")), pageHost.body().left() + 4, y + 24, 0xFFFFFFFF, false);
            if (shownRelayStatus != null) graphics.text(font, Component.translatable(shownRelayStatus),
                pageHost.body().left() + 4, y + 36, 0xFFFFFF77, false);
        }
        if (shownResult != null) graphics.text(font, Component.translatable(shownResult), pageHost.body().left() + 4,
            pageHost.body().top() + contentHeight - 20 - scroll.offset(), 0xFFFFFF77, false);
        graphics.disableScissor();
        if (shown != null && controls.stream().anyMatch(control -> control.widget().visible))
            net.methanium.veiled.client.onboarding.OnboardingExposure.roomTopic(pageHost.screen(), "host.admission", shown.session());
    }
    @Override public void unmount() {
        if (pageHost != null) controls.forEach(control -> pageHost.remove().accept(control.widget()));
        controls.clear();
        pageHost = null;
    }
}
