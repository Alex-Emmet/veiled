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
import net.methanium.veiled.game.role.RoleArchetype;

final class PlayerDiagramRenderer {
    private static final Identifier SEAT_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/seat.png");
    private static final Identifier EXECUTION_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/execution.png");
    private static final Identifier CLOCKWISE_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/clockwise.png");
    private static final Identifier BAD_SEAT_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/bad_seat.png");
    private static final Identifier THRONE_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/throne.png");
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
            DiagramInteractionSnapshot interaction, double mouseX, double mouseY) {
        DiagramLayout layout = PlayerDiagramLayout.calculate(viewport.left(), viewport.top(), viewport.right(), viewport.bottom(),
            view.tableLayout().seatCount(), view.tableLayout().executionSlotCount());
        PlayerDiagramModel model = PlayerDiagramModel.from(view);
        lastFrame = new PlayerDiagramFrame(layout, model);
        DiagramPlayer hovered = playerAt(mouseX, mouseY);
        hoveredPlayer = hovered == null ? null : hovered.player().id();
        Map<UUID, RoleArchetype> badTeamMembers = view.badTeamMembers().stream()
            .collect(java.util.stream.Collectors.toUnmodifiableMap(
                member -> member.playerId(),
                member -> member.archetype()
            ));
        extractNodes(graphics, minecraft, view, layout, layout.seats(), model.seats(), false, interaction, badTeamMembers);
        extractNodes(graphics, minecraft, view, layout, layout.executionSlots(), model.executionSlots(), true, interaction,
            badTeamMembers);
        extractClockwise(graphics, layout);
    }

    private void extractNodes(GuiGraphicsExtractor graphics, Minecraft minecraft, PlayerGameView view, DiagramLayout layout,
            List<DiagramPoint> points, Map<Integer, DiagramPlayer> occupants, boolean execution,
            DiagramInteractionSnapshot interaction, Map<UUID, RoleArchetype> badTeamMembers) {
        for (int index = 0; index < points.size(); index++) {
            DiagramPoint point = points.get(index);
            DiagramPlayer occupant = occupants.get(index);
            int x = left(point, layout.nodeSize());
            int y = top(point, layout.nodeSize());
            if (occupant != null) {
                extractInteractionBackdrop(graphics, view, x, y, layout.nodeSize(), occupant, interaction);
            }
            Identifier relationship = badTeamTexture(occupant, badTeamMembers);
            if (execution && relationship != null) {
                int framePadding = Math.max(2, (int) Math.round(2.0 * layout.scale()));
                int frameSize = layout.nodeSize() + framePadding * 2;
                blitScaledTexture(graphics, relationship,
                    (int) Math.round(point.centerX() - frameSize / 2.0),
                    (int) Math.round(point.centerY() - frameSize / 2.0),
                    frameSize, frameSize, NODE_TEXTURE_SIZE, NODE_TEXTURE_SIZE);
            }
            Identifier baseTexture = execution
                ? EXECUTION_TEXTURE
                : relationship != null ? relationship : SEAT_TEXTURE;
            blitScaledTexture(graphics, baseTexture, x, y,
                layout.nodeSize(), layout.nodeSize(), NODE_TEXTURE_SIZE, NODE_TEXTURE_SIZE);
            if (occupant != null) {
                List<DiagramMarker> markers = PlayerDiagramMarkerResolver.resolve(
                    view, occupant, interaction, hoveredPlayer);
                DiagramMarker marker = PlayerDiagramMarkerResolver.primary(markers);
                if (marker != null) {
                    renderMarker(graphics, layout, point, marker);
                }
                int face = layout.faceSize();
                PlayerFaceExtractor.extractRenderState(graphics, skins.skin(minecraft, occupant.player().id()),
                    x + (layout.nodeSize() - face) / 2, y + (layout.nodeSize() - face) / 2, face,
                    occupant.player().alive() ? 0xFFFFFFFF : 0x80FFFFFF);
            }
        }
    }

    private UUID hoveredPlayer;

    private static void renderMarker(GuiGraphicsExtractor graphics, DiagramLayout layout,
            DiagramPoint point, DiagramMarker marker) {
        int markerSize = (int) Math.round(MARKER_TEXTURE_SIZE * layout.scale());
        int color = marker.preview() && marker.type().fadePreview() ? 0x80FFFFFF : 0xFFFFFFFF;
        blitScaledTexture(graphics, marker.type().texture(),
            (int) Math.round(point.centerX() - markerSize / 2.0),
            (int) Math.round(point.centerY() - markerSize / 2.0),
            markerSize, markerSize, MARKER_TEXTURE_SIZE, MARKER_TEXTURE_SIZE, color);
    }

    private static Identifier badTeamTexture(DiagramPlayer player,
            Map<UUID, RoleArchetype> badTeamMembers) {
        if (player == null) return null;
        RoleArchetype archetype = badTeamMembers.get(player.player().id());
        if (archetype == null) return null;
        return switch (archetype) {
            case INSTIGATOR -> THRONE_TEXTURE;
            case ACCOMPLICE -> BAD_SEAT_TEXTURE;
            case VILLAGER, BURDENER -> null;
        };
    }

    private void extractInteractionBackdrop(GuiGraphicsExtractor graphics, PlayerGameView view, int x, int y, int size,
            DiagramPlayer player, DiagramInteractionSnapshot interaction) {
        if (!interaction.active()) return;
        UUID id = player.player().id();
        if (id.equals(interaction.rolePlayer())) {
            graphics.outline(x - 3, y - 3, size + 6, size + 6, 0xFFFFFF55);
            return;
        }
        if (interaction.selected(id)) {
            graphics.outline(x - 2, y - 2, size + 4, size + 4,
                interaction.pendingSubmission() ? 0xFFFFFFFF : 0xFF55FFFF);
            return;
        }
        if (id.equals(hoveredPlayer) && !interaction.pendingSubmission()
                && ClientTargetEligibility.evaluate(view, interaction, player.player()).selectable())
            graphics.outline(x - 2, y - 2, size + 4, size + 4, 0xFFFFFFFF);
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
        blitScaledTexture(graphics, texture, x, y, width, height, sourceWidth, sourceHeight, 0xFFFFFFFF);
    }

    private static void blitScaledTexture(GuiGraphicsExtractor graphics, Identifier texture, int x, int y,
            int width, int height, int sourceWidth, int sourceHeight, int color) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, 0, 0,
            width, height, sourceWidth, sourceHeight, sourceWidth, sourceHeight, color);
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
                if (eligibility.selectable() && !interaction.pendingSubmission()) {
                    Component hint = switch (interaction.targetSpec().kind()) {
                        case PLAYER -> Component.translatable("tooltip.veiled.target.click_select");
                        case PLAYER_LIST -> Component.translatable(interaction.selected(publicPlayer.id())
                            ? "tooltip.veiled.target.click_remove" : "tooltip.veiled.target.click_select");
                        case PLAYER_ROLE_GUESS, GUESS_LIST -> Component.translatable("tooltip.veiled.target.click_role");
                        case NONE, TEXT -> null;
                        case ROLE -> Component.translatable("tooltip.veiled.target.click_role");
                        case PLAYER_DIRECTION -> Component.translatable("tooltip.veiled.target.click_select");
                    };
                    if (hint != null) lines.add(hint.copy().withStyle(net.minecraft.ChatFormatting.GRAY));
                }
                Component reason = switch (eligibility.block()) {
                    case NONE -> null;
                    case SELF_NOT_ALLOWED -> Component.translatable("tooltip.veiled.target.self_not_allowed");
                    case PUBLICLY_DEAD -> Component.translatable("tooltip.veiled.target.must_be_living");
                    case PUBLICLY_ALIVE -> Component.translatable("tooltip.veiled.target.must_be_dead");
                    case EXCLUDED -> Component.translatable(interaction.targetSpec().exclusions().stream()
                        .filter(exclusion -> exclusion.player().equals(publicPlayer.id()))
                        .map(net.methanium.veiled.game.ability.TargetExclusion::reasonTranslationKey)
                        .findFirst().orElse("tooltip.veiled.target.excluded"));
                    case ALREADY_ON_EXECUTION_BOARD -> Component.translatable("tooltip.veiled.target.already_on_board");
                    case NOMINATION_RULE_BLOCKED -> Component.translatable("tooltip.veiled.target.cannot_nominate_now");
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
