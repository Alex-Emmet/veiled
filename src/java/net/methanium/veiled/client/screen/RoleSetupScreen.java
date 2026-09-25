package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientRoleSetupState;
import net.methanium.veiled.network.payload.SetRoleEnabledPayload;
import net.methanium.veiled.network.view.RoleSetupEntryView;
import net.methanium.veiled.network.view.RoleSetupView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RoleSetupScreen extends Screen {
    private int page;
    public RoleSetupScreen() { super(Component.translatable("screen.veiled.role_setup")); }

    public void refresh() { clearWidgets(); init(); }

    @Override
    protected void init() {
        RoleSetupView view = ClientRoleSetupState.view();
        if (view == null) return;
        int listTop = 46;
        int navigationY = height - 68;
        int backY = height - 44;
        int noteY = height - 16;
        int listBottom = navigationY - 6;
        int pageSize = Math.max(1, (listBottom - listTop) / 22);
        int pages = Math.max(1, (view.roles().size() + pageSize - 1) / pageSize);
        page = Math.max(0, Math.min(page, pages - 1));
        int start = page * pageSize;
        int y = listTop;
        for (int index = start; index < Math.min(view.roles().size(), start + pageSize); index++) {
            RoleSetupEntryView entry = view.roles().get(index);
            Component roleName = Component.translatable(entry.role().name());
            if (!entry.allowedByPreset()) roleName = roleName.copy().append(Component.literal(" *"));
            addRenderableWidget(Button.builder(roleName, ignored -> minecraft.gui.setScreen(new RoleInfoScreen(this, entry.role())))
                .bounds(width / 2 - 150, y, 210, 20).build());
            addRenderableWidget(Button.builder(Component.translatable(entry.enabled()
                    ? "screen.veiled.role_setup.enabled" : "screen.veiled.role_setup.disabled"), ignored ->
                ClientPlayNetworking.send(new SetRoleEnabledPayload(entry.role().id(), !entry.enabled())))
                .bounds(width / 2 + 65, y, 85, 20).build());
            y += 22;
        }
        if (pages > 1) {
            if (page > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored -> {
                page--; refresh();
            }).bounds(width / 2 - 150, navigationY, 70, 20).build());
            if (page + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored -> {
                page++; refresh();
            }).bounds(width / 2 + 80, navigationY, 70, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> minecraft.gui.setScreen(null))
            .bounds(width / 2 - 100, backY, 200, 20).build());
    }

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        RoleSetupView view = ClientRoleSetupState.view();
        if (view != null) {
            Component preset = Component.translatable("screen.veiled.role_setup.preset",
                view.presetId() == null ? "-" : view.presetId());
            graphics.text(font, preset, width / 2 - font.width(preset) / 2, 22, 0xFFFFFFFF, true);
        }
        graphics.text(font, Component.translatable("screen.veiled.role_setup.outside_preset"), width / 2 - 150,
            height - 16, 0xFFFFFFFF, false);
    }
}
