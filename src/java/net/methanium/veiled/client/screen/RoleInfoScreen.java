package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientRoleSetupState;
import net.methanium.veiled.network.payload.SetRoleEnabledPayload;
import net.methanium.veiled.network.view.RoleSetupEntryView;
import net.methanium.veiled.network.view.RolePublicView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;
import net.methanium.veiled.client.VeiledRoleText;

public final class RoleInfoScreen extends VeiledSubScreen {
    private final RolePublicView role;
    private final RoleInfoMode mode;

    public RoleInfoScreen(Screen back, RolePublicView role) {
        this(back, role, RoleInfoMode.READ_ONLY);
    }

    public RoleInfoScreen(Screen back, RolePublicView role, RoleInfoMode mode) {
        super(back, net.methanium.veiled.client.VeiledRoleText.roleName(role));
        this.role = role;
        this.mode = mode;
    }

    public boolean roleSetupMode() { return mode == RoleInfoMode.PREMATCH_SETUP; }

    @Override
    public void refreshFromView() { clearWidgets(); init(); }

    @Override
    protected void init() {
        if (roleSetupMode()) addSetupControls();
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds(width / 2 - 100, height - 34, 200, 20).build());
    }

    private void addSetupControls() {
        RoleSetupEntryView entry = ClientRoleSetupState.entry(role.id()).orElse(null);
        if (entry == null) return;
        Button checkbox = Button.builder(Component.literal(entry.selected() ? "[x]" : "[ ]"), ignored ->
            ClientPlayNetworking.send(new SetRoleEnabledPayload(role.id(), !entry.selected())))
            .bounds(width / 2 - 150, 28, 30, 20).build();
        checkbox.active = entry.selectable();
        addRenderableWidget(checkbox);
        Button state = Button.builder(Component.translatable("screen.veiled.role_setup.possible"), ignored -> {})
            .bounds(width / 2 - 116, 28, 156, 20).build();
        state.active = false;
        addRenderableWidget(state);
        Button toggle = Button.builder(Component.translatable(entry.selected()
                ? "screen.veiled.role_setup.disable" : "screen.veiled.role_setup.enable"), ignored ->
            ClientPlayNetworking.send(new SetRoleEnabledPayload(role.id(), !entry.selected())))
            .bounds(width / 2 + 46, 28, 104, 20).build();
        toggle.active = entry.selectable();
        addRenderableWidget(toggle);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int left = width / 2 - 150;
        int y = roleSetupMode() ? 64 : 42;
        Component identity = Component.empty().append(VeiledRoleText.archetype(role))
            .append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY)).append(VeiledRoleText.team(role));
        graphics.text(font, identity, left, y, 0xFFFFFFFF, true);
        y += font.lineHeight + 7;
        graphics.text(font, VeiledRoleText.timing(role), left, y, 0xFFFFFFFF, true);
        y += font.lineHeight + 8;
        graphics.text(font, Component.translatable("screen.veiled.role.ability").withStyle(ChatFormatting.BOLD), left, y, 0xFFFFFFFF, true);
        y += font.lineHeight + 3;
        y = drawWrapped(graphics, Component.translatable(role.ability()), left, y, 300, 2);
        y += 7;
        graphics.text(font, Component.translatable("screen.veiled.role.after_death").withStyle(ChatFormatting.GRAY, ChatFormatting.BOLD), left, y, 0xFFFFFFFF, true);
        y += font.lineHeight + 3;
        y = drawWrapped(graphics, Component.translatable(role.afterDeath()).withStyle(ChatFormatting.GRAY), left, y, 300, 2);
        y += 9;
        if (roleSetupMode() && ClientRoleSetupState.entry(role.id()).map(entry -> !entry.selectable()).orElse(false)) {
            graphics.text(font, Component.translatable("screen.veiled.role_setup.outside_preset").withStyle(ChatFormatting.GRAY), left, y, 0xFFFFFFFF, true);
            y += font.lineHeight + 5;
        }
        drawScores(graphics, left, y);
    }

    private int drawWrapped(GuiGraphicsExtractor graphics, Component text, int x, int y, int width, int gap) {
        for (var line : font.split(text, width)) {
            graphics.text(font, line, x, y, 0xFFFFFFFF, true);
            y += font.lineHeight + gap;
        }
        return y;
    }

    private void drawScores(GuiGraphicsExtractor graphics, int x, int y) {
        graphics.text(font, Component.translatable("screen.veiled.role.complexity", role.complexity()), x, y, 0xFFAAAAAA, true);
        graphics.text(font, Component.translatable("screen.veiled.role.stability", role.stability()), x + 95, y, 0xFFAAAAAA, true);
        Component mimicry = role.mimicry() < 0
            ? Component.translatable("screen.veiled.role.mimicry", Component.translatable("screen.veiled.role.not_applicable")
                .withStyle(ChatFormatting.GRAY))
            : Component.translatable("screen.veiled.role.mimicry", role.mimicry());
        graphics.text(font, mimicry, x + 185, y, 0xFFAAAAAA, true);
    }
}
