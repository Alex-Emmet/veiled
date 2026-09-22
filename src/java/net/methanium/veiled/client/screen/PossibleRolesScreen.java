package net.methanium.veiled.client.screen;

import java.util.List;
import net.methanium.veiled.client.ClientGameState;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class PossibleRolesScreen extends Screen implements LiveVeiledScreen {
    private static final int PAGE_SIZE = 8;
    private final Screen back;
    private final int page;

    public PossibleRolesScreen(Screen back, int page) {
        super(Component.translatable("screen.veiled.possible_roles"));
        this.back = back;
        this.page = page;
    }

    @Override protected void init() {
        var view = ClientGameState.view();
        if (view == null) return;
        List<net.methanium.veiled.network.view.RolePublicView> roles = view.possibleRoles();
        int pages = Math.max(1, (roles.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int safePage = Math.max(0, Math.min(page, pages - 1));
        int start = safePage * PAGE_SIZE;
        int y = 35;
        for (int index = start; index < Math.min(roles.size(), start + PAGE_SIZE); index++) {
            var role = roles.get(index);
            addRenderableWidget(Button.builder(Component.translatable(role.name()), button ->
                minecraft.gui.setScreen(new PossibleRoleDetailScreen(this, role)))
                .bounds(width / 2 - 120, y, 240, 20).build());
            y += 23;
        }
        if (safePage > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), button ->
            minecraft.gui.setScreen(new PossibleRolesScreen(back, safePage - 1)))
            .bounds(width / 2 - 120, y, 115, 20).build());
        if (safePage + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), button ->
            minecraft.gui.setScreen(new PossibleRolesScreen(back, safePage + 1)))
            .bounds(width / 2 + 5, y, 115, 20).build());
        y += 25;
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> minecraft.gui.setScreen(back))
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    @Override public void refreshFromView() { clearWidgets(); init(); }
}
