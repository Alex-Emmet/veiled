package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.client.setup.*;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.client.observer.GrimoireDisplayModel;
import net.methanium.veiled.client.presentation.ClientText;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireEntry;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.game.knowledge.information.value.InformationValueType;
import net.methanium.veiled.game.knowledge.information.value.PlayerRoleValue;

public final class PlayerDiagramRenderer {
    private static final Identifier SEAT_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/seat.png");
    private static final Identifier BURDENER_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/burdener.png");
    private static final Identifier EMPTY_SEAT_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/empty.png");
    private static final Identifier EXECUTION_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/execution.png");
    private static final Identifier CLOCKWISE_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/clockwise.png");
    private static final Identifier BAD_SEAT_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/bad_seat.png");
    private static final Identifier THRONE_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/throne.png");
    private static final Identifier LUNATIC_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/lunatic.png");
    private static final int NODE_TEXTURE_SIZE = 16;
    private static final int MARKER_TEXTURE_SIZE = 24;
    private static final int BADGE_TEXTURE_SIZE = 12;
    private static final int CLOCKWISE_TEXTURE_WIDTH = 48;
    private static final int CLOCKWISE_TEXTURE_HEIGHT = 16;

    private final DiagramBaseRenderer base = new DiagramBaseRenderer();
    private PlayerDiagramFrame lastFrame;
    private DiagramViewport cachedViewport;
    private DiagramLayout cachedLayout;
    private PlayerGameView cachedKnowledgeView;
    private net.methanium.veiled.network.view.reference.BookReferenceView cachedBook;
    private Map<UUID, RoleArchetype> cachedArchetypes = Map.of();
    private Object markerView;
    private DiagramInteractionSnapshot markerInteraction;
    private UUID markerHover;
    private final Map<UUID, List<DiagramMarker>> markerCache = new HashMap<>();

    private List<DiagramMarker> markers(PlayerGameView view, DiagramPlayer occupant,
            DiagramInteractionSnapshot interaction, UUID hovered) {
        if (markerView != view || !java.util.Objects.equals(markerInteraction, interaction)
                || !java.util.Objects.equals(markerHover, hovered)) {
            markerCache.clear();
            markerView = view;
            markerInteraction = interaction;
            markerHover = hovered;
        }
        var markers = markerCache.get(occupant.player().id());
        if (markers == null) {
            markers = PlayerDiagramMarkerResolver.resolve(view, occupant, interaction, hovered);
            markerCache.put(occupant.player().id(), markers);
        }
        return markers;
    }

    private List<DiagramMarker> publicMarkers(net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView view, UUID player) {
        if (markerView != view) {
            markerCache.clear();
            markerView = view;
        }
        return markerCache.computeIfAbsent(player, id -> PlayerDiagramMarkerResolver.resolvePublic(view, id));
    }

    private DiagramLayout layout(DiagramViewport viewport, net.methanium.veiled.network.view.gameplay.publicview.TableLayoutView table) {
        if (!viewport.equals(cachedViewport) || cachedLayout == null || cachedLayout.seats().size() != table.seatCount()
                || cachedLayout.executionSlots().size() != table.executionSlotCount()) {
            cachedLayout = PlayerDiagramLayout.calculate(viewport.left(), viewport.top(), viewport.right(), viewport.bottom(),
                table.seatCount(), table.executionSlotCount());
            cachedViewport = viewport;
        }
        return cachedLayout;
    }

    DiagramPoint center() {
        if (lastFrame == null) return null;
        DiagramLayout layout = lastFrame.layout();
        return new DiagramPoint(layout.centerX(), layout.centerY());
    }

    public void extract(GuiGraphicsExtractor graphics, Minecraft minecraft, PlayerGameView view, DiagramViewport viewport,
            DiagramInteractionSnapshot interaction, double mouseX, double mouseY) {
        DiagramLayout layout = layout(viewport, view.tableLayout());
        PlayerDiagramModel model = ClientDiagramModels.participant(view);
        var self = view.players().stream().filter(player -> player.id().equals(view.selfId())).findFirst().orElse(null);
        if (self != null && self.seatIndex() >= 0 && self.seatIndex() < layout.seats().size()) {
            var point = layout.seats().get(self.seatIndex());
            int x = left(point, layout.nodeSize()), y = top(point, layout.nodeSize());
            if (x >= viewport.left() && y >= viewport.top()
                    && x + layout.nodeSize() <= viewport.right() && y + layout.nodeSize() <= viewport.bottom())
                net.methanium.veiled.client.onboarding.ClientOnboarding.selfSeatAnchor(minecraft.gui.screen(),
                    new net.methanium.veiled.client.screen.widgets.UiRect(x, y, x + layout.nodeSize(), y + layout.nodeSize()));
        }
        if (lastFrame == null || lastFrame.layout() != layout || lastFrame.model() != model)
            lastFrame = new PlayerDiagramFrame(layout, model);
        DiagramPlayer hovered = playerAt(mouseX, mouseY);
        hoveredPlayer = hovered == null ? null : hovered.player().id();
        var reference = ClientBookReferenceState.viewForMatch(view.matchId());
        if (cachedKnowledgeView != view || cachedBook != reference) {
            cachedArchetypes = knownSeatArchetypes(view, reference);
            cachedKnowledgeView = view;
            cachedBook = reference;
        }
        Map<UUID, RoleArchetype> knownArchetypes = cachedArchetypes;
        extractNodes(graphics, minecraft, view, layout, layout.seats(), model.seats(), false, interaction, knownArchetypes);
        extractNodes(graphics, minecraft, view, layout, layout.executionSlots(), model.executionSlots(), true, interaction,
            knownArchetypes);
        extractClockwise(graphics, layout);
        // Draw all badges last so neighboring seats and action markers cannot cover them.
        renderPlayerBadges(graphics, layout, model,
            player -> DiagramBadge.resolve(view, player, interaction, markers(view, player, interaction, hoveredPlayer)));
    }

    private void extractNodes(GuiGraphicsExtractor graphics, Minecraft minecraft, PlayerGameView view, DiagramLayout layout,
            List<DiagramPoint> points, Map<Integer, DiagramPlayer> occupants, boolean execution,
            DiagramInteractionSnapshot interaction, Map<UUID, RoleArchetype> knownArchetypes) {
        for (int index = 0; index < points.size(); index++) {
            DiagramPoint point = points.get(index);
            DiagramPlayer occupant = occupants.get(index);
            int x = left(point, layout.nodeSize());
            int y = top(point, layout.nodeSize());
            Identifier relationship = knownSeatTexture(view, occupant, knownArchetypes);
            extractSeat(graphics, layout, point, occupant, execution, relationship);
            if (occupant != null) {
                base.face(graphics, minecraft, occupant, occupant.player().alive(), x, y, layout);
                if (execution && cachedViewport != null && x >= cachedViewport.left() && y >= cachedViewport.top()
                        && x + layout.nodeSize() <= cachedViewport.right() && y + layout.nodeSize() <= cachedViewport.bottom())
                    net.methanium.veiled.client.onboarding.OnboardingExposure.executionBoardVisible(view.matchId());
                List<DiagramMarker> markers = markers(view, occupant, interaction, hoveredPlayer);
                for (var marker : markers) {
                    if (marker.type() == DiagramMarkerType.NOMINATED) renderMarker(graphics, layout, point, marker);
                }
                DiagramMarker marker = markers.stream().filter(candidate -> candidate.source() == DiagramMarkerSource.ACTIVE_SELECTION
                    || candidate.source() == DiagramMarkerSource.HOVER_PREVIEW).findFirst().orElse(null);
                if (marker != null) {
                    renderMarker(graphics, layout, point, marker);
                }
            }
        }
    }

    private UUID hoveredPlayer;
    private GrimoireDisplayModel observerGrimoire;
    private Map<UUID, GrimoireEntry> observerEntries = Map.of();

    void extractPublic(GuiGraphicsExtractor graphics, Minecraft minecraft,
            net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView view, GrimoireDisplayModel grimoire,
            DiagramViewport viewport, int mouseX, int mouseY) {
        if (observerGrimoire != grimoire) {
            observerGrimoire = grimoire;
            observerEntries = grimoire == null ? Map.of() : grimoire.entries().stream()
                .collect(java.util.stream.Collectors.toMap(GrimoireEntry::player, entry -> entry));
        }
        var layout = layout(viewport, view.tableLayout());
        var model = ClientDiagramModels.observer(view);
        if (lastFrame == null || lastFrame.layout() != layout || lastFrame.model() != model)
            lastFrame = new PlayerDiagramFrame(layout, model);
        extractPublicNodes(graphics, minecraft, view, layout, layout.seats(), model.seats(), false);
        extractPublicNodes(graphics, minecraft, view, layout, layout.executionSlots(), model.executionSlots(), true);
        renderPlayerBadges(graphics, layout, model, player -> DiagramBadge.observerBadges(
            DiagramBadge.publicBadges(view.publicActionMarkers(), player.player().id()), observerEntries.get(player.player().id())));
        var hovered = playerAt(mouseX, mouseY);
        if (hovered != null) {
            var lines = new ArrayList<Component>();
            lines.add(Component.literal(hovered.player().name()));
            var entry = observerEntries.get(hovered.player().id());
            boolean alive = entry == null ? hovered.player().alive() : entry.alive();
            lines.add(Component.translatable(alive ? "status.veiled.alive" : "status.veiled.dead"));
            if (entry != null) {
                lines.add(ClientText.team(entry.team()));
                lines.addAll(PlayerDiagramTooltip.grimoireLines(entry));
            }
            for (var marker : publicMarkers(view, hovered.player().id()))
                lines.add(DiagramMarkerText.description(marker));
            graphics.setComponentTooltipForNextFrame(minecraft.font, lines, mouseX, mouseY);
        }
    }

    private void extractPublicNodes(GuiGraphicsExtractor graphics, Minecraft minecraft,
            net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView view, DiagramLayout layout,
            List<DiagramPoint> points, Map<Integer, DiagramPlayer> occupants, boolean execution) {
        for (int index = 0; index < points.size(); index++) {
            var point = points.get(index);
            int x = left(point, layout.nodeSize());
            int y = top(point, layout.nodeSize());
            var occupant = occupants.get(index);
            var entry = occupant == null ? null : observerEntries.get(occupant.player().id());
            Identifier relationship = entry == null ? null : seatTexture(RoleArchetype.valueOf(entry.archetype()));
            if (relationship == null && entry != null && entry.team().equals("BAD")) relationship = BAD_SEAT_TEXTURE;
            extractSeat(graphics, layout, point, occupant, execution, relationship);
            if (occupant == null) continue;

            base.face(graphics, minecraft, occupant, entry == null ? occupant.player().alive() : entry.alive(), x, y, layout);
            for (var marker : publicMarkers(view, occupant.player().id())) {
                if (marker.type() == DiagramMarkerType.NOMINATED) renderMarker(graphics, layout, point, marker);
            }
        }
    }

    private void extractSeat(GuiGraphicsExtractor graphics, DiagramLayout layout, DiagramPoint point,
            DiagramPlayer occupant, boolean execution, Identifier relationship) {
        if (execution && relationship != null) {
            int framePadding = Math.max(2, (int) Math.round(2.0 * layout.scale()));
            int frameSize = layout.nodeSize() + framePadding * 2;
            blitScaledTexture(graphics, relationship,
                (int) Math.round(point.centerX() - frameSize / 2.0),
                (int) Math.round(point.centerY() - frameSize / 2.0),
                frameSize, frameSize, NODE_TEXTURE_SIZE, NODE_TEXTURE_SIZE);
        }

        Identifier texture = execution ? EXECUTION_TEXTURE
            : occupant == null ? EMPTY_SEAT_TEXTURE : relationship != null ? relationship : SEAT_TEXTURE;
        base.seat(graphics, texture, left(point, layout.nodeSize()), top(point, layout.nodeSize()), layout.nodeSize());
    }

    private static void renderMarker(GuiGraphicsExtractor graphics, DiagramLayout layout,
            DiagramPoint point, DiagramMarker marker) {
        int markerSize = (int) Math.round(MARKER_TEXTURE_SIZE * layout.scale());
        int color = marker.preview() && marker.type().fadePreview() ? 0x80FFFFFF : 0xFFFFFFFF;
        blitScaledTexture(graphics, marker.texture(),
            (int) Math.round(point.centerX() - markerSize / 2.0),
            (int) Math.round(point.centerY() - markerSize / 2.0),
            markerSize, markerSize, MARKER_TEXTURE_SIZE, MARKER_TEXTURE_SIZE, color);
    }

    private static Map<UUID, RoleArchetype> knownSeatArchetypes(PlayerGameView view,
            net.methanium.veiled.network.view.reference.BookReferenceView reference) {
        Map<UUID, RoleArchetype> archetypes = new HashMap<>();
        // Use explicit reports only. Candidate lists do not identify a particular player.
        for (var knowledge : view.knowledge()) {
            var value = knowledge.value();
            List<PlayerRoleValue> roles = switch (value.type()) {
                case ROLE -> knowledge.subject().players().size() == 1
                    ? List.of(new PlayerRoleValue(knowledge.subject().players().getFirst(), value.roleId())) : List.of();
                case PLAYER_ROLE_PAIRS -> value.playerRoles();
                case GRIMOIRE -> value.grimoire().stream()
                    .map(entry -> new PlayerRoleValue(entry.player(), entry.roleId())).toList();
                default -> List.of();
            };
            for (var role : roles) {
                if (reference != null) {
                    reference.roles().stream()
                        .filter(definition -> definition.id().equals(role.roleId()))
                        .findFirst()
                        .ifPresent(definition -> archetypes.put(role.player(),
                            RoleArchetype.valueOf(definition.archetype())));
                }
            }
            if (value.type() == InformationValueType.ARCHETYPE
                    && knowledge.subject().players().size() == 1) {
                archetypes.put(knowledge.subject().players().getFirst(), RoleArchetype.valueOf(value.roleId()));
            }
        }
        archetypes.entrySet().removeIf(entry -> entry.getValue() != RoleArchetype.BURDENER);
        archetypes.remove(view.selfId());
        if (view.ownRole() != null && RoleArchetype.BURDENER.name().equals(view.ownRole().archetype())) {
            archetypes.put(view.selfId(), RoleArchetype.BURDENER);
        }
        for (var member : view.badTeamMembers()) archetypes.put(member.playerId(), member.archetype());
        return archetypes;
    }

    private static Identifier knownSeatTexture(PlayerGameView view, DiagramPlayer player,
            Map<UUID, RoleArchetype> knownArchetypes) {
        if (player == null) return null;
        if (!player.player().id().equals(view.selfId()) && view.roleState().knownLunaticPlayers().contains(player.player().id()))
            return LUNATIC_TEXTURE;
        return seatTexture(knownArchetypes.get(player.player().id()));
    }

    private static Identifier seatTexture(RoleArchetype archetype) {
        if (archetype == null) return null;
        return switch (archetype) {
            case INSTIGATOR -> THRONE_TEXTURE;
            case ACCOMPLICE -> BAD_SEAT_TEXTURE;
            case BURDENER -> BURDENER_TEXTURE;
            case VILLAGER, NEUTRAL -> null;
        };
    }

    private static void extractClockwise(GuiGraphicsExtractor graphics, DiagramLayout layout) {
        int width = layout.clockwiseSize();
        int height = Math.max(1, (int) Math.round(width * (double) CLOCKWISE_TEXTURE_HEIGHT / CLOCKWISE_TEXTURE_WIDTH));
        blitScaledTexture(graphics, CLOCKWISE_TEXTURE,
            (int) Math.round(layout.centerX() - width / 2.0),
            (int) Math.round(layout.centerY() - layout.radius() + layout.nodeSize() / 2.0 + layout.scaledSize(4)),
            width, height, CLOCKWISE_TEXTURE_WIDTH, CLOCKWISE_TEXTURE_HEIGHT);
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

    public void extractTooltip(GuiGraphicsExtractor graphics, Minecraft minecraft, PlayerGameView view,
            DiagramInteractionSnapshot interaction, int mouseX, int mouseY) {
        DiagramPlayer hovered = playerAt(mouseX, mouseY);
        if (hovered == null) return;
        List<Component> lines = new ArrayList<>(PlayerDiagramTooltip.lines(view, hovered));
        for (var marker : markers(view, hovered, interaction, hovered.player().id()))
            lines.add(DiagramMarkerText.description(marker).copy().withStyle(net.minecraft.ChatFormatting.GRAY));
        if (interaction.active() && !interaction.readOnly()) {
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
                        .map(net.methanium.veiled.game.mechanics.ability.target.TargetExclusion::reasonTranslationKey)
                        .findFirst().orElse("tooltip.veiled.target.excluded"));
                    case ALREADY_ON_EXECUTION_BOARD -> Component.translatable("tooltip.veiled.target.already_on_board");
                    case NOMINATION_RULE_BLOCKED -> Component.translatable("tooltip.veiled.target.cannot_nominate_now");
                };
                if (reason != null) lines.add(reason);
            }
        }
        graphics.setComponentTooltipForNextFrame(minecraft.font, lines, mouseX, mouseY);
    }

    private static void renderPlayerBadges(GuiGraphicsExtractor graphics, DiagramLayout layout, PlayerDiagramModel model,
            java.util.function.Function<DiagramPlayer, List<DiagramBadge>> badges) {
        for (var player : model.players()) {
            var point = DiagramCoordinates.point(layout, player.location());
            if (point != null) renderBadges(graphics, layout, point, badges.apply(player));
        }
    }

    private static void renderBadges(GuiGraphicsExtractor graphics, DiagramLayout layout, DiagramPoint point,
            List<DiagramBadge> badges) {
        int size = layout.scaledSize(BADGE_TEXTURE_SIZE);
        int overlap = layout.scaledSize(6);
        boolean right = point.centerX() >= layout.centerX();
        int x = left(point, layout.nodeSize()) + (right ? layout.nodeSize() - overlap : overlap - size);
        int y = top(point, layout.nodeSize()) + overlap - size;
        for (var badge : badges) {
            blitScaledTexture(graphics, badge.texture(), x, y, size, size, BADGE_TEXTURE_SIZE, BADGE_TEXTURE_SIZE);
            x += right ? overlap : -overlap;
            y -= overlap;
        }
    }

    DiagramPlayer playerAt(double mouseX, double mouseY) {
        if (lastFrame == null) return null;
        DiagramLayout layout = lastFrame.layout();
        PlayerDiagramModel model = lastFrame.model();
        DiagramPlayer best = null;
        double bestDistanceSquared = Double.POSITIVE_INFINITY;
        double hitRadius = layout.hitSize() / 2.0;
        double maxDistanceSquared = hitRadius * hitRadius;
        // Keep execution slots first, including ties with a nearby seat.
        for (var group : List.of(model.executionSlots(), model.seats())) {
            for (var occupant : group.values()) {
                var point = DiagramCoordinates.point(layout, occupant.location());
                if (point == null) continue;
                double distance = distanceSquared(point, mouseX, mouseY);
                if (distance <= maxDistanceSquared && distance < bestDistanceSquared) {
                    best = occupant;
                    bestDistanceSquared = distance;
                }
            }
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
