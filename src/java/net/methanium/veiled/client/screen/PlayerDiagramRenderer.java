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
import net.methanium.veiled.game.information.ObservationType;

final class PlayerDiagramRenderer {
    private static final Identifier SEAT_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seat.png");
    private static final Identifier EXECUTION_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/execution.png");
    private static final Identifier CLOCKWISE_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/clockwise.png");
    private static final Identifier KILL_MARKER_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/kill_marker.png");
    private static final Identifier PROTECTED_MARKER_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/protected_marker.png");
    private static final Identifier GENERIC_MARKER_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/generic_marker.png");
    private static final Identifier BAD_SEAT_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/bad_seat.png");
    private static final Identifier THRONE_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/throne.png");
    private static final int NODE_TEXTURE_SIZE = 16;
    private static final int MARKER_TEXTURE_SIZE = 24;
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
        boolean badTeam = "BAD".equals(view.ownTeam());
        var knownBad = view.knowledge().stream()
            .filter(entry -> entry.type() == ObservationType.PLAYER_TEAM && entry.targetPlayer() != null
                && "BAD".equals(entry.value().roleId()))
            .map(entry -> entry.targetPlayer()).collect(java.util.stream.Collectors.toSet());
        var knownInstigators = view.knowledge().stream()
            .filter(entry -> entry.type() == ObservationType.PLAYER_ARCHETYPE && entry.targetPlayer() != null
                && "INSTIGATOR".equals(entry.value().roleId()))
            .map(entry -> entry.targetPlayer()).collect(java.util.stream.Collectors.toSet());
        if (badTeam) knownBad.add(view.selfId());
        if ("INSTIGATOR".equals(view.ownArchetype())) knownInstigators.add(view.selfId());
        extractNodes(graphics, minecraft, layout, layout.seats(), model.seats(), false, interaction,
            badTeam, knownBad, knownInstigators);
        extractNodes(graphics, minecraft, layout, layout.executionSlots(), model.executionSlots(), true, interaction,
            badTeam, knownBad, knownInstigators);
        extractClockwise(graphics, layout);
    }

    private void extractNodes(GuiGraphicsExtractor graphics, Minecraft minecraft, DiagramLayout layout,
            List<DiagramPoint> points, Map<Integer, DiagramPlayer> occupants, boolean execution,
            DiagramInteractionSnapshot interaction, boolean badTeam, java.util.Set<UUID> knownBad,
            java.util.Set<UUID> knownInstigators) {
        for (int index = 0; index < points.size(); index++) {
            DiagramPoint point = points.get(index);
            DiagramPlayer occupant = occupants.get(index);
            int x = left(point, layout.nodeSize());
            int y = top(point, layout.nodeSize());
            if (occupant != null) {
                extractInteractionBackdrop(graphics, x, y, layout.nodeSize(), occupant, interaction);
                extractOwnActionBackdrops(graphics, x, y, layout.nodeSize(), occupant.ownActions());
            }
            Identifier seat = execution ? EXECUTION_TEXTURE : seatTexture(occupant, badTeam, knownBad, knownInstigators);
            blitScaledTexture(graphics, seat, x, y,
                layout.nodeSize(), layout.nodeSize(), NODE_TEXTURE_SIZE, NODE_TEXTURE_SIZE);
            if (occupant != null) {
                Identifier marker = targetMarker(occupant.player().id(), interaction);
                if (marker != null) {
                    int markerSize = (int) Math.round(MARKER_TEXTURE_SIZE * layout.scale());
                    blitScaledTexture(graphics, marker,
                        (int) Math.round(point.centerX() - markerSize / 2.0),
                        (int) Math.round(point.centerY() - markerSize / 2.0),
                        markerSize, markerSize, MARKER_TEXTURE_SIZE, MARKER_TEXTURE_SIZE);
                }
                int face = layout.faceSize();
                PlayerFaceExtractor.extractRenderState(graphics, skins.skin(minecraft, occupant.player().id()),
                    x + (layout.nodeSize() - face) / 2, y + (layout.nodeSize() - face) / 2, face,
                    occupant.player().alive() ? 0xFFFFFFFF : 0x80FFFFFF);
            }
        }
    }

    private static Identifier targetMarker(UUID player, DiagramInteractionSnapshot interaction) {
        if (!interaction.active() || interaction.nomination() || !interaction.selected(player)) return null;
        String ability = interaction.abilityId();
        if (ability != null && ability.endsWith("_kill")) return KILL_MARKER_TEXTURE;
        if ("monk_protect".equals(ability)) return PROTECTED_MARKER_TEXTURE;
        return GENERIC_MARKER_TEXTURE;
    }

    private static Identifier seatTexture(DiagramPlayer player, boolean badTeam,
            java.util.Set<UUID> knownBad, java.util.Set<UUID> knownInstigators) {
        if (player == null || !badTeam) return SEAT_TEXTURE;
        UUID id = player.player().id();
        if (knownInstigators.contains(id)) return THRONE_TEXTURE;
        if (knownBad.contains(id)) return BAD_SEAT_TEXTURE;
        return SEAT_TEXTURE;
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
