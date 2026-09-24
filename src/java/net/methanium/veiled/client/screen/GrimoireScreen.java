package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.game.information.GrimoireEntry;
import net.methanium.veiled.client.ClientGameState;

public final class GrimoireScreen extends VeiledSubScreen {
    private final java.util.List<GrimoireEntry> entries;

    public GrimoireScreen(Screen back, java.util.List<GrimoireEntry> entries) {
        super(back, Component.translatable("knowledge.veiled.grimoire"));
        this.entries = entries;
    }

    @Override
    protected void init() {
        int y = 35;
        var view = ClientGameState.view();
        if (view != null) {
            for (GrimoireEntry entry : entries) {
                String player = view.players().stream().filter(value -> value.id().equals(entry.player()))
                    .map(value -> value.name()).findFirst().orElse(entry.player().toString());
                Component role = view.roleGuide().stream().map(net.methanium.veiled.network.view.RoleGuideEntryView::role).toList().stream().filter(value -> value.id().equals(entry.roleId()))
                    .map(value -> Component.translatable(value.name())).findFirst()
                    .orElseGet(() -> Component.translatable("role.veiled." + entry.roleId() + ".name"));
                Component statuses = entry.marks().isEmpty()
                    ? Component.translatable("knowledge.veiled.grimoire.no_modifiers")
                    : Component.literal(String.join(", ", entry.marks().stream().map(mark -> switch (mark.type()) {
                        case STATUS -> Component.translatable("status.veiled." + mark.detailId()).getString();
                        case PROTECTED -> Component.translatable("knowledge.veiled.grimoire.protected").getString();
                        case MURDER_TARGET -> Component.translatable("knowledge.veiled.grimoire.murder_target").getString();
                    }).toList()));
                addRenderableWidget(Button.builder(Component.translatable("knowledge.veiled.grimoire.entry", player,
                    role, Component.translatable(entry.alive() ? "knowledge.veiled.alive" : "knowledge.veiled.dead"), statuses), button -> {})
                    .bounds(width / 2 - 150, y, 300, 20).build());
                y += 25;
            }
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> goBack())
            .bounds(width / 2 - 100, y, 200, 20).build());
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 12, 0xFFFFFFFF, true);
    }
}
