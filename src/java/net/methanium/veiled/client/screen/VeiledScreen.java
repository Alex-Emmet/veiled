package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.network.payload.ReadyPayload;
import net.methanium.veiled.network.payload.ToggleHandPayload;

public final class VeiledScreen
        extends Screen implements LiveVeiledScreen {
    private static final Identifier HOTBAR_SPRITE =
        Identifier.fromNamespaceAndPath("minecraft", "hud/hotbar");
    private static final Identifier HOTBAR_SELECTION_SPRITE =
        Identifier.fromNamespaceAndPath("minecraft", "hud/hotbar_selection");
    private static final Identifier HOTBAR_OFFHAND_LEFT_SPRITE =
        Identifier.fromNamespaceAndPath("minecraft", "hud/hotbar_offhand_left");
    private static final Identifier HOTBAR_OFFHAND_RIGHT_SPRITE =
        Identifier.fromNamespaceAndPath("minecraft", "hud/hotbar_offhand_right");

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
                Component.translatable(view.nightReady() ? "gui.veiled.ready_locked" : "gui.veiled.ready"),
                button -> ClientPlayNetworking.send(new ReadyPayload())
            ).bounds(x, 110, 200, 20).build();
            ready.active = !view.nightReady();
            addRenderableWidget(ready);
        }

        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.knowledge"), button ->
            minecraft.gui.setScreen(new KnowledgeScreen(this))
        ).bounds(x, 135, 200, 20).build());

        if (view != null && view.phase() == MatchPhase.MEETING
                && view.meeting().state() == MeetingState.DISCUSSION) {
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.nominate"), button ->
                minecraft.gui.setScreen(new PlayerSelectScreen(this))
            ).bounds(x, 160, 200, 20).build());
        }

        var hand = view == null ? HandState.DOWN : view.players().stream()
            .filter(player -> player.id().equals(view.selfId()))
            .map(net.methanium.veiled.network.view.PlayerPublicView::handState)
            .findFirst().orElse(HandState.DOWN);
        addRenderableWidget(Button.builder(
            Component.translatable(hand == HandState.UP ? "gui.veiled.lower_hand" : "gui.veiled.raise_hand"),
            button -> ClientPlayNetworking.send(new ToggleHandPayload())
        ).bounds(x, 185, 200, 20).build());

        int promptY = 210;
        if (view != null) {
            for (var prompt : view.prompts().stream()
                    .filter(net.methanium.veiled.network.view.PendingPromptView::canAnswer).toList()) {
                addRenderableWidget(Button.builder(Component.translatable("gui.veiled.choose_ability",
                    Component.translatable("ability.veiled." + prompt.abilityId() + ".name")), button ->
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

        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.close"), button -> onClose())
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
        renderHotbar(graphics);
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

    private void renderHotbar(
        GuiGraphicsExtractor graphics
    ) {
        var player = minecraft.player;
        if (player == null) return;

        int hotbarX = HotbarLayout.x(graphics.guiWidth());
        int hotbarY = HotbarLayout.y(graphics.guiHeight());
        graphics.blitSprite(
            RenderPipelines.GUI_TEXTURED,
            HOTBAR_SPRITE,
            hotbarX,
            hotbarY,
            HotbarLayout.WIDTH,
            HotbarLayout.HEIGHT
        );
        graphics.blitSprite(
            RenderPipelines.GUI_TEXTURED,
            HOTBAR_SELECTION_SPRITE,
            hotbarX - 1 + player.getInventory().getSelectedSlot() * HotbarLayout.SLOT_SIZE,
            hotbarY - 1,
            24,
            23
        );

        for (int slot = 0; slot < HotbarLayout.SLOT_COUNT; slot++) {
            var stack = player.getInventory().getItem(slot);
            int itemX = HotbarLayout.itemX(graphics.guiWidth(), slot);
            int itemY = HotbarLayout.itemY(graphics.guiHeight());
            graphics.item(stack, itemX, itemY);
            graphics.itemDecorations(font, stack, itemX, itemY);
        }

        var offhand = player.getOffhandItem();
        if (offhand.isEmpty()) return;

        boolean offhandIsLeft = player.getMainArm() == HumanoidArm.RIGHT;
        graphics.blitSprite(
            RenderPipelines.GUI_TEXTURED,
            offhandIsLeft ? HOTBAR_OFFHAND_LEFT_SPRITE : HOTBAR_OFFHAND_RIGHT_SPRITE,
            offhandIsLeft ? hotbarX - 29 : hotbarX + HotbarLayout.WIDTH,
            hotbarY - 1,
            29,
            24
        );
        int offhandX = offhandIsLeft ? hotbarX - 26 : hotbarX + 101;
        int offhandY = hotbarY + 3;
        graphics.item(offhand, offhandX, offhandY);
        graphics.itemDecorations(font, offhand, offhandX, offhandY);
    }
}
