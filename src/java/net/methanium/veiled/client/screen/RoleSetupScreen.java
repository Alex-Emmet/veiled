package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientRoleSetupState;
import net.methanium.veiled.network.payload.SetRoleEnabledPayload;
import net.methanium.veiled.network.view.RoleSetupEntryView;
import net.methanium.veiled.network.view.RoleSetupView;
import net.methanium.veiled.network.view.RoleSetupAvailability;
import net.methanium.veiled.game.role.RoleArchetype;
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
        int listTop = 78;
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
            String mark = entry.selectable() ? (entry.selected() ? "[x]" : "[ ]") : "[-]";
            Button checkbox = Button.builder(Component.literal(mark), ignored ->
                ClientPlayNetworking.send(new SetRoleEnabledPayload(entry.role().id(), !entry.selected())))
                .bounds(width / 2 - 150, y, 30, 20).build();
            checkbox.active = entry.selectable();
            addRenderableWidget(checkbox);
            Component roleName = Component.translatable(entry.role().name());
            if (!entry.selectable()) roleName = roleName.copy().withStyle(net.minecraft.ChatFormatting.DARK_GRAY);
            addRenderableWidget(Button.builder(roleName, ignored -> minecraft.gui.setScreen(
                    new RoleInfoScreen(this, entry.role(), net.methanium.veiled.client.screen.RoleInfoMode.PREMATCH_SETUP)))
                .bounds(width / 2 - 116, y, 266, 20).build());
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
            Component players = Component.translatable("screen.veiled.role_setup.players", view.playerCount());
            graphics.text(font, players, width / 2 - font.width(players) / 2, 34, 0xFFFFFFFF, false);
            int summaryY = 48;
            for (var summary : view.archetypes()) {
                Component line = Component.literal(summary.archetype() + "  preset " + summary.presetCount()
                    + "  enabled " + summary.selectedCandidates());
                graphics.text(font, line, width / 2 - 150, summaryY, 0xFFFFFFFF, false);
                summaryY += font.lineHeight;
            }
            Component status = view.valid()
                ? Component.translatable("screen.veiled.role_setup.valid")
                : Component.translatable("screen.veiled.role_setup.invalid");
            graphics.text(font, status, width / 2 - 150, height - 28,
                view.valid() ? 0xFF55FF55 : 0xFFFF5555, false);
            if (!view.valid() && !view.issues().isEmpty()) {
                graphics.text(font, Component.literal(view.issues().get(0).message()), width / 2 - 150,
                    height - 16, 0xFFFF5555, false);
            }
        }
    }
}
