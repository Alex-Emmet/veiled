package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.network.view.PlayerGameView;

final class PlayerDiagramRenderer {
    private final DiagramSkinCache skins = new DiagramSkinCache();
    private PlayerDiagramFrame lastFrame;

    void extract(GuiGraphicsExtractor graphics, Minecraft minecraft, PlayerGameView view, DiagramViewport viewport) {
        DiagramLayout layout = PlayerDiagramLayout.calculate(viewport.left(), viewport.top(), viewport.right(), viewport.bottom(),
            view.tableLayout().seatCount(), view.tableLayout().executionSlotCount());
        PlayerDiagramModel model = PlayerDiagramModel.from(view);
        lastFrame = new PlayerDiagramFrame(layout, model);
        extractNodes(graphics, minecraft, layout, model, layout.seats(), model.seats(), false);
        extractNodes(graphics, minecraft, layout, model, layout.executionSlots(), model.executionSlots(), true);
        graphics.centeredText(minecraft.font, Component.literal("↻"), (int) layout.centerX(), (int) layout.centerY(), 0xFFFFFFFF);
    }

    private void extractNodes(GuiGraphicsExtractor graphics, Minecraft minecraft, DiagramLayout layout,
            PlayerDiagramModel model, List<DiagramPoint> points, Map<Integer, DiagramPlayer> occupants, boolean execution) {
        for (int index = 0; index < points.size(); index++) {
            DiagramPoint point = points.get(index);
            DiagramPlayer occupant = occupants.get(index);
            int x = left(point, layout.nodeSize());
            int y = top(point, layout.nodeSize());
            if (occupant != null) extractOwnActionBackdrops(graphics, x, y, layout.nodeSize(), occupant.ownActions());
            int fill = execution ? (occupant == null ? 0xCC401818 : 0xCC703030) : (occupant == null ? 0xCC303030 : 0xCC505050);
            graphics.fill(x, y, x + layout.nodeSize(), y + layout.nodeSize(), fill);
            graphics.outline(x, y, layout.nodeSize(), layout.nodeSize(), execution ? 0xFFC07070 : 0xFF909090);
            if (occupant != null) {
                int face = layout.faceSize();
                PlayerFaceExtractor.extractRenderState(graphics, skins.skin(minecraft, occupant.player().id()),
                    x + (layout.nodeSize() - face) / 2, y + (layout.nodeSize() - face) / 2, face,
                    occupant.player().alive() ? 0xFFFFFFFF : 0x80FFFFFF);
            }
        }
    }

    private static void extractOwnActionBackdrops(GuiGraphicsExtractor graphics, int x, int y, int size, List<?> actions) {
        for (int index = 0; index < actions.size(); index++) {
            int padding = index + 1;
            graphics.outline(x - padding, y - padding, size + padding * 2, size + padding * 2, 0xFFFFFFFF);
        }
    }

    void extractTooltip(GuiGraphicsExtractor graphics, Minecraft minecraft, PlayerGameView view, int mouseX, int mouseY) {
        DiagramPlayer hovered = hoveredPlayer(mouseX, mouseY);
        if (hovered != null) graphics.setComponentTooltipForNextFrame(minecraft.font, PlayerDiagramTooltip.lines(view, hovered), mouseX, mouseY);
    }

    private DiagramPlayer hoveredPlayer(double mouseX, double mouseY) {
        if (lastFrame == null) return null;
        DiagramLayout layout = lastFrame.layout();
        PlayerDiagramModel model = lastFrame.model();
        for (var entry : model.executionSlots().entrySet()) {
            int index = entry.getKey();
            if (index >= 0 && index < layout.executionSlots().size() && contains(layout.executionSlots().get(index), layout.nodeSize(), mouseX, mouseY)) return entry.getValue();
        }
        for (var entry : model.seats().entrySet()) {
            int index = entry.getKey();
            if (index >= 0 && index < layout.seats().size() && contains(layout.seats().get(index), layout.nodeSize(), mouseX, mouseY)) return entry.getValue();
        }
        return null;
    }

    private static boolean contains(DiagramPoint point, int size, double x, double y) {
        return x >= point.centerX() - size / 2.0 && x < point.centerX() + size / 2.0
            && y >= point.centerY() - size / 2.0 && y < point.centerY() + size / 2.0;
    }

    private static int left(DiagramPoint point, int size) { return (int) Math.round(point.centerX() - size / 2.0); }
    private static int top(DiagramPoint point, int size) { return (int) Math.round(point.centerY() - size / 2.0); }
}

record PlayerDiagramFrame(DiagramLayout layout, PlayerDiagramModel model) {}
