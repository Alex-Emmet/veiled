package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.AbilityView;

final class PlayerDiagramRenderer {
    private static final Identifier SEAT_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seat.png");
    private static final Identifier EXECUTION_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/execution.png");
    private static final Identifier CLOCKWISE_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/clockwise.png");
    private static final int NODE_TEXTURE_SIZE = 14;
    private static final int CLOCKWISE_TEXTURE_SIZE = 48;

    private final DiagramSkinCache skins = new DiagramSkinCache();
    private PlayerDiagramFrame lastFrame;

    DiagramPoint center() {
        if (lastFrame == null) return null;
        DiagramLayout layout = lastFrame.layout();
        return new DiagramPoint(layout.centerX(), layout.centerY());
    }

    void extract(GuiGraphicsExtractor graphics, Minecraft minecraft, PlayerGameView view, DiagramViewport viewport,
            DiagramInteractionSnapshot interaction) {
        DiagramLayout layout = PlayerDiagramLayout.calculate(viewport.left(), viewport.top(), viewport.right(), viewport.bottom(),
            view.tableLayout().seatCount(), view.tableLayout().executionSlotCount());
        PlayerDiagramModel model = PlayerDiagramModel.from(view);
        lastFrame = new PlayerDiagramFrame(layout, model);
        extractNodes(graphics, minecraft, layout, layout.seats(), model.seats(), false, interaction);
        extractNodes(graphics, minecraft, layout, layout.executionSlots(), model.executionSlots(), true, interaction);
        extractClockwise(graphics, layout);
    }

    private void extractNodes(GuiGraphicsExtractor graphics, Minecraft minecraft, DiagramLayout layout,
            List<DiagramPoint> points, Map<Integer, DiagramPlayer> occupants, boolean execution, DiagramInteractionSnapshot interaction) {
        for (int index = 0; index < points.size(); index++) {
            DiagramPoint point = points.get(index);
            DiagramPlayer occupant = occupants.get(index);
            int x = left(point, layout.nodeSize());
            int y = top(point, layout.nodeSize());
            if (occupant != null) {
                extractInteractionBackdrop(graphics, x, y, layout.nodeSize(), occupant, interaction);
                extractOwnActionBackdrops(graphics, x, y, layout.nodeSize(), occupant.ownActions());
            }
            blitScaledTexture(graphics, execution ? EXECUTION_TEXTURE : SEAT_TEXTURE, x, y,
                layout.nodeSize(), layout.nodeSize(), NODE_TEXTURE_SIZE, NODE_TEXTURE_SIZE);
            if (occupant != null) {
                int face = layout.faceSize();
                PlayerFaceExtractor.extractRenderState(graphics, skins.skin(minecraft, occupant.player().id()),
                    x + (layout.nodeSize() - face) / 2, y + (layout.nodeSize() - face) / 2, face,
                    occupant.player().alive() ? 0xFFFFFFFF : 0x80FFFFFF);
            }
        }
    }

    private static void extractInteractionBackdrop(GuiGraphicsExtractor graphics, int x, int y, int size,
            DiagramPlayer player, DiagramInteractionSnapshot interaction) {
        if (!interaction.active()) return;
        UUID id = player.player().id();
        if (id.equals(interaction.rolePlayer())) {
            graphics.outline(x - 3, y - 3, size + 6, size + 6, 0xFFFFFF55);
            return;
        }
        if (interaction.selected(id)) graphics.outline(x - 2, y - 2, size + 4, size + 4,
            interaction.pendingSubmission() ? 0xFFFFFFFF : 0xFF55FFFF);
    }

    private static void extractClockwise(GuiGraphicsExtractor graphics, DiagramLayout layout) {
        int size = layout.clockwiseSize();
        blitScaledTexture(graphics, CLOCKWISE_TEXTURE,
            (int) Math.round(layout.centerX() - size / 2.0),
            (int) Math.round(layout.centerY() - size / 2.0),
            size, size, CLOCKWISE_TEXTURE_SIZE, CLOCKWISE_TEXTURE_SIZE);
    }

    private static void blitScaledTexture(GuiGraphicsExtractor graphics, Identifier texture, int x, int y,
            int width, int height, int sourceWidth, int sourceHeight) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, 0, 0,
            width, height, sourceWidth, sourceHeight, sourceWidth, sourceHeight);
    }

    private static void extractOwnActionBackdrops(GuiGraphicsExtractor graphics, int x, int y, int size, List<AbilityView> actions) {
        for (int index = 0; index < actions.size(); index++) {
            int padding = index + 1;
            graphics.outline(x - padding, y - padding, size + padding * 2, size + padding * 2, 0xFFFFFFFF);
        }
    }

    void extractTooltip(GuiGraphicsExtractor graphics, Minecraft minecraft, PlayerGameView view,
            DiagramInteractionSnapshot interaction, int mouseX, int mouseY) {
        DiagramPlayer hovered = playerAt(mouseX, mouseY);
        if (hovered == null) return;
        List<Component> lines = new ArrayList<>(PlayerDiagramTooltip.lines(view, hovered));
        if (interaction.active()) {
            var publicPlayer = view.players().stream().filter(player -> player.id().equals(hovered.player().id())).findFirst().orElse(null);
            if (publicPlayer != null) {
                ClientTargetEligibility eligibility = ClientTargetEligibility.evaluate(view, interaction, publicPlayer);
                Component reason = switch (eligibility.block()) {
                    case NONE -> null;
                    case SELF_NOT_ALLOWED -> Component.translatable("tooltip.veiled.target.self_not_allowed");
                    case PUBLICLY_DEAD -> Component.translatable("tooltip.veiled.target.must_be_living");
                    case ALREADY_ON_EXECUTION_BOARD -> Component.translatable("tooltip.veiled.target.already_on_board");
                };
                if (reason != null) lines.add(reason);
            }
        }
        graphics.setComponentTooltipForNextFrame(minecraft.font, lines, mouseX, mouseY);
    }

    DiagramPlayer playerAt(double mouseX, double mouseY) {
        if (lastFrame == null) return null;
        DiagramLayout layout = lastFrame.layout();
        PlayerDiagramModel model = lastFrame.model();
        DiagramPlayer best = null;
        double bestDistanceSquared = Double.POSITIVE_INFINITY;
        double hitRadius = layout.hitSize() / 2.0;
        double maxDistanceSquared = hitRadius * hitRadius;
        for (var entry : model.executionSlots().entrySet()) {
            int index = entry.getKey();
            if (index < 0 || index >= layout.executionSlots().size()) continue;
            double distance = distanceSquared(layout.executionSlots().get(index), mouseX, mouseY);
            if (distance <= maxDistanceSquared && distance < bestDistanceSquared) { best = entry.getValue(); bestDistanceSquared = distance; }
        }
        for (var entry : model.seats().entrySet()) {
            int index = entry.getKey();
            if (index < 0 || index >= layout.seats().size()) continue;
            double distance = distanceSquared(layout.seats().get(index), mouseX, mouseY);
            if (distance <= maxDistanceSquared && distance < bestDistanceSquared) { best = entry.getValue(); bestDistanceSquared = distance; }
        }
        return best;
    }

    private static double distanceSquared(DiagramPoint point, double x, double y) {
        double dx = x - point.centerX();
        double dy = y - point.centerY();
        return dx * dx + dy * dy;
    }

    private static int left(DiagramPoint point, int size) { return (int) Math.round(point.centerX() - size / 2.0); }
    private static int top(DiagramPoint point, int size) { return (int) Math.round(point.centerY() - size / 2.0); }
}

record PlayerDiagramFrame(DiagramLayout layout, PlayerDiagramModel model) {}
