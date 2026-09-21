package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.network.payload.ReadyPayload;
import net.methanium.veiled.network.payload.ToggleHandPayload;

public final class VeiledScreen
        extends Screen implements LiveVeiledScreen {

    public VeiledScreen() {
        super(
            Component.translatable(
                "screen.veiled.main"
            )
        );
    }

    @Override
    protected void init() {
        int x = width / 2 - 100;
        var view = ClientGameState.view();

        addRenderableWidget(
            Button.builder(
                Component.translatable(
                    "screen.veiled.role"
                ),
                button ->
                    minecraft.gui
                        .setScreen(
                            new RoleScreen(
                                this
                            )
                        )
            )
            .bounds(
                x,
                35,
                200,
                20
            )
            .build()
        );

        if (view != null && view.phase() == MatchPhase.NIGHT_SELECTION) {
            Button ready = Button.builder(
                Component.literal(view.nightReady() ? "Ready (locked)" : "Ready"),
                button -> ClientPlayNetworking.send(new ReadyPayload())
            ).bounds(x, 110, 200, 20).build();
            ready.active = !view.nightReady();
            addRenderableWidget(ready);
        }

        addRenderableWidget(Button.builder(Component.literal("Knowledge"), button ->
            minecraft.gui.setScreen(new KnowledgeScreen(this))
        ).bounds(x, 135, 200, 20).build());

        if (view != null && view.phase() == MatchPhase.MEETING
                && view.meeting().state() == MeetingState.DISCUSSION) {
            addRenderableWidget(Button.builder(Component.literal("Nominate"), button ->
                minecraft.gui.setScreen(new PlayerSelectScreen(this))
            ).bounds(x, 160, 200, 20).build());
        }

        var hand = view == null ? HandState.DOWN : view.players().stream()
            .filter(player -> player.id().equals(view.selfId()))
            .map(net.methanium.veiled.network.view.PlayerPublicView::handState)
            .findFirst().orElse(HandState.DOWN);
        addRenderableWidget(Button.builder(
            Component.literal(hand == HandState.UP ? "Lower hand" : "Raise hand"),
            button -> ClientPlayNetworking.send(new ToggleHandPayload())
        ).bounds(x, 185, 200, 20).build());

        int promptY = 210;
        if (view != null) {
            for (var prompt : view.prompts().stream()
                    .filter(net.methanium.veiled.network.view.PendingPromptView::canAnswer).toList()) {
                addRenderableWidget(Button.builder(Component.literal(prompt.abilityId() + " - Choose"), button ->
                    minecraft.gui.setScreen(new PromptSelectScreen(this, prompt))
                ).bounds(x, promptY, 200, 20).build());
                promptY += 25;
            }
        }

        addRenderableWidget(
            Button.builder(
                Component.translatable(
                    "screen.veiled.game"
                ),
                button ->
                    minecraft.gui
                        .setScreen(
                            new GameInfoScreen(
                                this
                            )
                        )
            )
            .bounds(
                x,
                60,
                200,
                20
            )
            .build()
        );

        if (view != null && view.abilities().stream().anyMatch(ability -> ability.manual())) {
            addRenderableWidget(
            Button.builder(
                Component.translatable(
                    "screen.veiled.actions"
                ),
                button ->
                    minecraft.gui
                        .setScreen(
                            new ActionScreen(
                                this
                            )
                        )
            )
            .bounds(
                x,
                85,
                200,
                20
            )
            .build()
            );
        }

        addRenderableWidget(Button.builder(Component.literal("Close"), button -> onClose())
            .bounds(x, promptY, 200, 20).build());
    }

    @Override
    public void refreshFromView() {
        clearWidgets();
        init();
    }

    @Override
    public void extractRenderState(
        GuiGraphicsExtractor graphics,
        int mouseX,
        int mouseY,
        float delta
    ) {
        super.extractRenderState(
            graphics,
            mouseX,
            mouseY,
            delta
        );

        graphics.text(
            font,
            title,
            width / 2
                - font.width(title) / 2,
            12,
            0xFFFFFFFF,
            true
        );

        renderSummary(graphics);
        renderLowerHotbar(graphics);
    }

    private void renderSummary(
        GuiGraphicsExtractor graphics
    ) {
        var view = ClientGameState.view();
        if (view == null) return;
        graphics.text(
            font,
            Component.literal(view.alive() ? "Alive" : "Dead"),
            12,
            height - 32,
            view.alive() ? 0xFF55FF55 : 0xFFFF5555,
            false
        );
    }

    private void renderLowerHotbar(
        GuiGraphicsExtractor graphics
    ) {
        graphics.text(
            font,
            Component.literal("H hand   R ready"),
            width - 120,
            height - 18,
            0xFFCCCCCC,
            false
        );
    }
}
