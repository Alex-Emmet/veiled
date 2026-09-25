package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.network.payload.ReadyPayload;
import net.methanium.veiled.network.payload.ToggleHandPayload;

public final class VeiledScreen
        extends HotbarInventoryScreen implements LiveVeiledScreen {
    private final PlayerDiagramRenderer diagram = new PlayerDiagramRenderer();
    private final java.util.UUID initialAbility;
    public VeiledScreen(Player player) {
        this(player, null);
    }
    public VeiledScreen(Player player, java.util.UUID initialAbility) {
        super(
            player,
            Component.translatable(
                "screen.veiled.main"
            )
        );
        this.initialAbility = initialAbility;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        var view = ClientGameState.view();
        if (view != null) {
            int margin = 8;
            diagram.extract(graphics, minecraft, view,
                new DiagramViewport(margin, 28, width - margin, HotbarLayout.diagramBottom(height)));
        }
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    protected void initVeiledWidgets() {
        int x = width / 2 - 100;
        var view = ClientGameState.view();

        if (view == null) {
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.close"), button -> onClose())
                .bounds(x, 60, 200, 20).build());
            return;
        }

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

        if (view.phase() == MatchPhase.NIGHT_SELECTION) {
            Button ready = Button.builder(
                Component.translatable(view.nightReady() ? "gui.veiled.ready_locked" : "gui.veiled.ready"),
                button -> ClientPlayNetworking.send(new ReadyPayload())
            ).bounds(x, 110, 200, 20).build();
            ready.active = !view.nightReady();
            addRenderableWidget(ready);
        }

        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.knowledge"), button ->
            minecraft.gui.setScreen(new KnowledgeScreen(this))
        ).bounds(x, 135, 200, 20).build());

        if (view.phase() == MatchPhase.MEETING
                && view.meeting().state() == MeetingState.DISCUSSION) {
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.nominate"), button ->
                minecraft.gui.setScreen(new PlayerSelectScreen(this))
            ).bounds(x, 160, 200, 20).build());
        }

        var hand = view.players().stream()
            .filter(player -> player.id().equals(view.selfId()))
            .map(net.methanium.veiled.network.view.PlayerPublicView::handState)
            .findFirst().orElse(HandState.DOWN);
        addRenderableWidget(Button.builder(
            Component.translatable(hand == HandState.UP ? "gui.veiled.lower_hand" : "gui.veiled.raise_hand"),
            button -> ClientPlayNetworking.send(new ToggleHandPayload())
        ).bounds(x, 185, 200, 20).build());

        int promptY = 210;
        for (var prompt : view.prompts().stream()
                .filter(net.methanium.veiled.network.view.PendingPromptView::canAnswer).toList()) {
            Component promptLabel = prompt.abilityId() == null
                ? Component.translatable("screen.veiled.prompt")
                : Component.translatable("ability.veiled." + prompt.abilityId() + ".name");
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.choose_ability",
                promptLabel), button ->
                minecraft.gui.setScreen(new PromptSelectScreen(this, prompt))
            ).bounds(x, promptY, 200, 20).build());
            promptY += 25;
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

        if (view.abilities().stream().anyMatch(ability -> ability.manual())) {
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

        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.close"), button -> onClose())
            .bounds(x, promptY, 200, 20).build());
    }

    @Override
    public void refreshFromView() {
        rebuildWidgets();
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
        var view = ClientGameState.view();
        if (view != null) diagram.extractTooltip(graphics, minecraft, view, mouseX, mouseY);
    }

    private void renderSummary(
        GuiGraphicsExtractor graphics
    ) {
        var view = ClientGameState.view();
        if (view == null) return;
        graphics.text(
            font,
            Component.translatable(view.alive() ? "status.veiled.alive" : "status.veiled.dead"),
            12,
            height - 32,
            view.alive() ? 0xFF55FF55 : 0xFFFF5555,
            false
        );
    }

}
