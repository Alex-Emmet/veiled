package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.client.setup.*;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;

import net.methanium.veiled.client.screen.widgets.UiRect;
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
    private static final Identifier BAD_SEAT_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/bad_seat.png");
    private static final Identifier THRONE_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/throne.png");
    private static final Identifier LUNATIC_TEXTURE = Identifier.fromNamespaceAndPath(
        "veiled", "textures/gui/sprites/ui/seats/lunatic.png");
    private static final DiagramTableRenderer TABLE = new DiagramTableRenderer();

    private final DiagramBaseRenderer base = new DiagramBaseRenderer();
    private final SeatBadgeRenderer badges = new SeatBadgeRenderer();

    /** Paints the table again from the wood of the new resource packs. */
    public static void resourcesChanged() { TABLE.close(); }
    private PlayerDiagramFrame lastFrame;
    private DiagramViewport cachedViewport;
    private DiagramLayout cachedLayout;
    private UiRect cachedBoard;
    private PlayerGameView cachedKnowledgeView;
    private net.methanium.veiled.network.view.reference.BookReferenceView cachedBook;
    private Map<UUID, RoleArchetype> cachedArchetypes = Map.of();
    /** How one seat looks. Empty seats have none. */
    private record SeatLook(Identifier chair, boolean alive, int color, int nameColor) {}

<<<<<<< Updated upstream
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
        if (!viewport.equals(cachedViewport) || cachedLayout == null
                || cachedLayout.seats().size() != table.seatCount()
                || cachedLayout.executionSlots().size() != table.executionSlotCount()) {
            cachedLayout = PlayerDiagramLayout.calculate(viewport, table.seatCount(), table.executionSlotCount());
=======
    private DiagramLayout layout(DiagramViewport viewport, net.methanium.veiled.network.view.gameplay.publicview.TableLayoutView table, int selfSeat, UiRect board) {
        if (!viewport.equals(cachedViewport) || cachedLayout == null || cachedSelfSeat != selfSeat || !java.util.Objects.equals(board, cachedBoard)
                || cachedLayout.seats().size() != table.seatCount()
                || cachedLayout.executionSlots().size() != table.executionSlotCount()) {
            cachedLayout = PlayerDiagramLayout.calculate(viewport, table.seatCount(), table.executionSlotCount(), selfSeat);
            if (board != null) cachedLayout = cachedLayout.withBoard(board);
            cachedBoard = board;
>>>>>>> Stashed changes
            cachedViewport = viewport;
        }
        return cachedLayout;
    }

    /** A picked player stays framed. The board area moves the execution slots onto the table. */
    public void extract(GuiGraphicsExtractor graphics, Minecraft minecraft, PlayerGameView view, DiagramViewport viewport,
            DiagramInteractionSnapshot interaction, UUID picked, UiRect board, double mouseX, double mouseY) {
        var self = view.players().stream().filter(player -> player.id().equals(view.selfId())).findFirst().orElse(null);
<<<<<<< Updated upstream
        DiagramLayout layout = layout(viewport, view.tableLayout());
=======
        DiagramLayout layout = layout(viewport, view.tableLayout(), self == null ? -1 : self.seatIndex(), board);
>>>>>>> Stashed changes
        PlayerDiagramModel model = ClientDiagramModels.participant(view);
        if (self != null && self.seatIndex() >= 0 && self.seatIndex() < layout.seats().size()) {
            var bounds = node(layout, layout.seats().get(self.seatIndex()));
            if (inside(viewport, bounds))
                net.methanium.veiled.client.onboarding.ClientOnboarding.selfSeatAnchor(minecraft.gui.screen(), bounds);
        }
        if (lastFrame == null || lastFrame.layout() != layout || lastFrame.model() != model)
            lastFrame = new PlayerDiagramFrame(layout, model);
        var reference = ClientBookReferenceState.viewForMatch(view.matchId());
        if (cachedKnowledgeView != view || cachedBook != reference) {
            cachedArchetypes = knownSeatArchetypes(view, reference);
            cachedKnowledgeView = view;
            cachedBook = reference;
        }

        var hovered = playerAt(mouseX, mouseY);
        var framed = hovered != null ? hovered : picked == null ? null
            : model.players().stream().filter(player -> player.player().id().equals(picked)).findFirst().orElse(null);
        var lit = new ArrayList<DiagramTableRenderer.RimArc>();
        if (framed != null) neighbours(layout, model, framed, lit);
        for (var ability : view.abilities()) {
            if (!ability.instanceId().equals(interaction.actionHandle()) && "cartographer".equals(ability.presentationId())
                    && SeatAction.tonight(view, ability) && ability.selectedTarget() != null && ability.selectedTarget().players().size() == 2) {
                var targets = ability.selectedTarget().players();
                arc(layout, model, targets.getFirst(), targets.getLast(), 0xFF8EE07A, 0xFF5E9450, lit);
            }
        }
        var targets = interaction.orderedPlayers();
        if ("cartographer".equals(interaction.presentationId()) && targets.size() == 2)
            arc(layout, model, targets.getFirst(), targets.getLast(), interaction.draft() ? 0xFFFFCE64 : 0xFF8EE07A, interaction.draft() ? 0xFFD69E34 : 0xFF5E9450, lit);

        boolean possible = executionsPossible(view);
        extractSeats(graphics, minecraft, layout, model, view.selfId(), possible, lit, player -> {
            var id = player.player().id();
            boolean unavailable = unavailable(view, interaction, id);
            return new SeatLook(knownSeatTexture(view, player, cachedArchetypes), player.player().alive(), unavailable ? UNAVAILABLE : 0xFFFFFFFF,
                interaction.selected(id) ? interaction.draft() ? 0xFFFFC44D : 0xFF8EE07A
                    : SeatAction.nominated(view.meeting(), id) ? 0xFFFFC44D : unavailable || !player.player().alive() ? 0xFF9A9A9A : 0xFFFFFFFF);
        });
        if (cachedViewport != null) for (int index : model.executionSlots().keySet())
            if (index >= 0 && index < layout.executionSlots().size() && inside(cachedViewport, slot(layout, layout.executionSlots().get(index))))
                net.methanium.veiled.client.onboarding.OnboardingExposure.executionBoardVisible(view.matchId());
        if (board == null) extractExecutionLabel(graphics, minecraft, layout, model, possible);

        // All badges come last so neighboring seats cannot cover them.
        extractBadges(graphics, minecraft, layout, model, player -> DiagramBadge.resolve(view, player, interaction),
            player -> SeatAction.of(view, player.player().id(), interaction));
        if (framed != null && DiagramCoordinates.point(layout, framed.location()) instanceof DiagramPoint point)
            extractFocus(graphics, layout, point, framed.location() instanceof DiagramLocation.Seat);
    }

    /** Lights the rim between the seats on either side of a player. */
    private static void neighbours(DiagramLayout layout, PlayerDiagramModel model, DiagramPlayer player, List<DiagramTableRenderer.RimArc> lit) {
        var seats = model.players().stream().sorted(java.util.Comparator.comparingInt(other -> other.player().seatIndex())).toList();
        if (seats.size() <= 2) return;
        int index = seats.indexOf(player);
        arc(layout, model, seats.get(Math.floorMod(index - 1, seats.size())).player().id(), seats.get((index + 1) % seats.size()).player().id(), 0xFFDEC698, 0xFFB0946A, lit);
    }

    private static void arc(DiagramLayout layout, PlayerDiagramModel model, UUID from, UUID to, int light, int shade, List<DiagramTableRenderer.RimArc> lit) {
        var start = seat(layout, model, from);
        var end = seat(layout, model, to);
        if (start != null && end != null) lit.add(new DiagramTableRenderer.RimArc(layout.angle(start), layout.angle(end), light, shade));
    }
    private static DiagramPoint seat(DiagramLayout layout, PlayerDiagramModel model, UUID id) {
        return model.players().stream().filter(player -> player.player().id().equals(id)).findFirst()
            .map(player -> DiagramCoordinates.point(layout, new DiagramLocation.Seat(player.player().seatIndex()))).orElse(null);
    }

    private void extractSeats(GuiGraphicsExtractor graphics, Minecraft minecraft, DiagramLayout layout, PlayerDiagramModel model, UUID self, boolean executions,
            List<DiagramTableRenderer.RimArc> lit, java.util.function.Function<DiagramPlayer, SeatLook> looks) {
        for (boolean upper : new boolean[] {true, false}) {
            for (int index = 0; index < layout.seats().size(); index++) {
                var point = layout.seats().get(index);
                if (layout.upper(point) != upper) continue;
                var occupant = model.seats().get(index);
                var look = occupant == null ? null : looks.apply(occupant);
                extractSeat(graphics, node(layout, point), look);
                if (look != null) base.face(graphics, minecraft, occupant, look.alive(), face(layout, point, false), look.color());
            }
            if (upper) TABLE.extract(graphics, layout.table(), lit);
        }

        for (int index = 0; index < layout.executionSlots().size(); index++) {
            var point = layout.executionSlots().get(index);
            var occupant = model.executionSlots().get(index);
            var look = occupant == null ? null : looks.apply(occupant);
            extractSlot(graphics, slot(layout, point), look, look != null ? look.color() : executions ? 0xFFFFFFFF : UNAVAILABLE);
            if (look != null) base.face(graphics, minecraft, occupant, look.alive(), face(layout, point, true), look.color());
        }

        // A player on the execution board still owns their chair.
        for (var player : model.players()) {
            var point = DiagramCoordinates.point(layout, new DiagramLocation.Seat(player.player().seatIndex()));
            if (point == null) continue;
            boolean seated = player.location() instanceof DiagramLocation.Seat;
            var look = looks.apply(player);
            extractLabel(graphics, minecraft.font, layout, point, player.player().name(), player.player().id().equals(self), look.alive(), seated ? look.nameColor() : 0xFF9A9A9A);
        }
    }

    private void extractBadges(GuiGraphicsExtractor graphics, Minecraft minecraft, DiagramLayout layout, PlayerDiagramModel model,
            java.util.function.Function<DiagramPlayer, List<DiagramBadge>> known, java.util.function.Function<DiagramPlayer, List<SeatAction>> actions) {
        for (var player : model.players()) {
            var point = DiagramCoordinates.point(layout, player.location());
            if (point == null) continue;
            badges.known(graphics, minecraft.font, layout, point, known.apply(player));
            badges.actions(graphics, minecraft.font, layout, point, player.location() instanceof DiagramLocation.Seat, actions.apply(player));
        }
    }

    private static boolean unavailable(PlayerGameView view, DiagramInteractionSnapshot interaction, UUID id) {
        return interaction.active() && !interaction.readOnly() && interaction.targetSpec().maximumPlayers() > 0 && !interaction.selected(id)
            && view.players().stream().anyMatch(player -> player.id().equals(id)
                && !ClientTargetEligibility.evaluate(view, interaction.targetSpec(), interaction.nomination(), player).selectable());
    }

    private static boolean executionsPossible(PlayerGameView view) {
        return switch (view.phase()) {
            case STARTING, MORNING, FREE_DAY, MEETING, GAME_END -> true;
            case RETURN_HOME, NIGHT_SELECTION, NIGHT_RESOLUTION -> false;
        };
    }

    private static final int UNAVAILABLE = 0x73FFFFFF, BOOK_RIGHT = 60, BOOK_BOTTOM = 42;
    private static final int PAPER = 0xFFFBF1DC, PAPER_EDGE = 0xFF2A1A0E, INK = 0xFF3B2A1E;

    private static void extractLabel(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, DiagramLayout layout,
            DiagramPoint point, String name, boolean self, boolean alive, int color) {
        if (!layout.labelled() && !self) return;
        int centerX = (int) Math.round(point.centerX());
        int top = (int) Math.round(point.centerY()) + (layout.upper(point) ? -layout.scaledSize(PlayerDiagramLayout.LABEL_ABOVE) : layout.scaledSize(PlayerDiagramLayout.LABEL_TOP));
        if (self) name = Component.translatable("gui.veiled.table.you").getString();
        int edge = (int) (2 * Math.min(centerX, graphics.guiWidth() - centerX)) - 4;
        int limit = Math.min(edge, graphics.guiWidth() >= 600 ? 84 : layout.seats().size() <= 12 ? 54 : 62);
        if (font.width(name) > limit) name = font.plainSubstrByWidth(name, limit - font.width("…")) + "…";
        int width = font.width(name), left = centerX - width / 2;
        // Upper names on the left make way for the book.
        if (top < BOOK_BOTTOM && centerX >= BOOK_RIGHT) left = Math.max(left, BOOK_RIGHT);
        if (self) {
            graphics.fill(left - 4, top - 2, left + width + 3, top + 10, PAPER_EDGE);
            graphics.fill(left - 3, top - 1, left + width + 2, top + 9, PAPER);
            graphics.text(font, name, left, top, INK, false);
        } else {
            graphics.fill(left - 2, top - 1, left + width + 1, top + 9, 0x96000000);
            graphics.text(font, name, left, top, color, true);
        }
        if (!alive) graphics.fill(left - 1, top + 4, left + width, top + 5, self ? INK : 0xFF9A9A9A);
    }

    private static void extractExecutionLabel(GuiGraphicsExtractor graphics, Minecraft minecraft, DiagramLayout layout, PlayerDiagramModel model, boolean possible) {
        if (layout.executionSlots().isEmpty() || !layout.labelled()) return;
        var names = model.executionSlots().entrySet().stream().sorted(Map.Entry.comparingByKey()).map(entry -> entry.getValue().player().name()).toList();
        String label = names.isEmpty() ? Component.translatable("gui.veiled.table.execution").getString() : String.join(", ", names);
        int limit = Math.max(52, (int) (layout.executionSlots().size() * (PlayerDiagramLayout.SLOT_SIZE + PlayerDiagramLayout.SLOT_GAP) * layout.slotScale()) + 4);
        var font = minecraft.font;
        if (font.width(label) > limit) label = font.plainSubstrByWidth(label, limit - font.width("…")) + "…";
        int top = (int) Math.round(layout.executionSlots().getFirst().centerY() + PlayerDiagramLayout.SLOT_SIZE * layout.slotScale() / 2) + 2;
        graphics.text(font, label, (int) Math.round(layout.centerX()) - font.width(label) / 2, top, possible || !names.isEmpty() ? 0xFFFF8A7A : 0xFF80605A, true);
    }

    private static void extractFocus(GuiGraphicsExtractor graphics, DiagramLayout layout, DiagramPoint point, boolean seated) {
        boolean above = seated && layout.upper(point);
        int x = (int) Math.round(point.centerX()), y = (int) Math.round(point.centerY());
        int half = layout.scaledSize(17), top = y - layout.scaledSize(layout.labelled() && above ? 29 : 18), bottom = y + layout.scaledSize(layout.labelled() && seated && !above ? 28 : 18);
        for (int corner = 0; corner < 4; corner++) {
            boolean right = (corner & 1) == 1, low = corner > 1;
            int left = right ? x + half - 6 : x - half;
            graphics.fill(left, low ? bottom - 1 : top, left + 6, low ? bottom : top + 1, 0xFFFFFFFF);
            graphics.fill(right ? x + half - 1 : x - half, low ? bottom - 6 : top, right ? x + half : x - half + 1, low ? bottom : top + 6, 0xFFFFFFFF);
        }
    }

    private static boolean inside(DiagramViewport viewport, UiRect bounds) {
        return bounds.left() >= viewport.left() && bounds.top() >= viewport.top()
            && bounds.right() <= viewport.right() && bounds.bottom() <= viewport.bottom();
    }

    private static UiRect node(DiagramLayout layout, DiagramPoint point) {
        int width = layout.scaledSize(PlayerDiagramLayout.NODE_WIDTH), height = layout.scaledSize(PlayerDiagramLayout.NODE_HEIGHT);
        int left = (int) Math.round(point.centerX() - width / 2.0), top = (int) Math.round(point.centerY() - PlayerDiagramLayout.NODE_ABOVE * layout.scale());
        return new UiRect(left, top, left + width, top + height);
    }

    private static UiRect slot(DiagramLayout layout, DiagramPoint point) {
        int size = Math.max(1, (int) Math.round(PlayerDiagramLayout.SLOT_SIZE * layout.slotScale()));
        int left = (int) Math.round(point.centerX() - size / 2.0), top = (int) Math.round(point.centerY() - size / 2.0);
        return new UiRect(left, top, left + size, top + size);
    }

    private static UiRect face(DiagramLayout layout, DiagramPoint point, boolean execution) {
        int size = Math.max(1, (int) Math.round(PlayerDiagramLayout.FACE_SIZE * (execution ? layout.slotScale() : layout.scale())));
        int left = (int) Math.round(point.centerX() - size / 2.0), top = (int) Math.round(point.centerY() - size / 2.0);
        return new UiRect(left, top, left + size, top + size);
    }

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
<<<<<<< Updated upstream
        var layout = layout(viewport, view.tableLayout());
=======
        var layout = layout(viewport, view.tableLayout(), -1, null);
>>>>>>> Stashed changes
        var model = ClientDiagramModels.observer(view);
        if (lastFrame == null || lastFrame.layout() != layout || lastFrame.model() != model)
            lastFrame = new PlayerDiagramFrame(layout, model);
        var hovered = playerAt(mouseX, mouseY);
        var lit = new ArrayList<DiagramTableRenderer.RimArc>();
        if (hovered != null) neighbours(layout, model, hovered, lit);
        extractSeats(graphics, minecraft, layout, model, null, true, lit, player -> {
            var entry = observerEntries.get(player.player().id());
            boolean alive = entry == null ? player.player().alive() : entry.alive();
            Identifier chair = entry == null ? null : seatTexture(RoleArchetype.valueOf(entry.archetype()));
            if (chair == null && entry != null && entry.team().equals("BAD")) chair = BAD_SEAT_TEXTURE;
            return new SeatLook(chair, alive, 0xFFFFFFFF, SeatAction.nominated(view.meeting(), player.player().id()) ? 0xFFFFC44D : alive ? 0xFFFFFFFF : 0xFF9A9A9A);
        });
        extractExecutionLabel(graphics, minecraft, layout, model, true);
        extractBadges(graphics, minecraft, layout, model, player -> DiagramBadge.observerBadges(
            DiagramBadge.publicBadges(view.publicActionMarkers(), player.player().id()), observerEntries.get(player.player().id())),
            player -> SeatAction.publicActions(view.meeting(), player.player().id()));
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
            for (var marker : PlayerDiagramMarkerResolver.resolvePublic(view, hovered.player().id()))
                lines.add(DiagramMarkerText.description(marker));
            graphics.setComponentTooltipForNextFrame(minecraft.font, lines, mouseX, mouseY);
        }
    }

    private static void extractSeat(GuiGraphicsExtractor graphics, UiRect bounds, SeatLook look) {
        blitScaledTexture(graphics, look == null ? EMPTY_SEAT_TEXTURE : look.chair() != null ? look.chair() : SEAT_TEXTURE,
            bounds.left(), bounds.top(), bounds.width(), bounds.height(), PlayerDiagramLayout.NODE_WIDTH, PlayerDiagramLayout.NODE_HEIGHT, look == null ? 0xFFFFFFFF : look.color());
    }

    private static void extractSlot(GuiGraphicsExtractor graphics, UiRect bounds, SeatLook look, int color) {
        // The role color frames an occupied slot so moving to the board does not hide it.
        if (look != null && look.chair() != null) graphics.outline(bounds.left() - 2, bounds.top() - 2, bounds.width() + 4, bounds.height() + 4,
            look.chair() == BURDENER_TEXTURE ? 0xFFDEA422 : look.chair() == LUNATIC_TEXTURE ? 0xFF8C7AB8 : 0xFFBA3026);
        blitScaledTexture(graphics, EXECUTION_TEXTURE, bounds.left(), bounds.top(), bounds.width(), bounds.height(),
            PlayerDiagramLayout.SLOT_SIZE, PlayerDiagramLayout.SLOT_SIZE, color);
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

    private static void blitScaledTexture(GuiGraphicsExtractor graphics, Identifier texture, int x, int y,
            int width, int height, int sourceWidth, int sourceHeight, int color) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, 0, 0,
            width, height, sourceWidth, sourceHeight, sourceWidth, sourceHeight, color);
    }

    /** What is true about the hovered player right now. A reason says why they cannot be chosen. */
    public record Notes(UUID player, Component name, boolean alive, List<Component> details,
            boolean selectable, boolean selected, Component reason) {
        public List<Component> lines() {
            var lines = new ArrayList<Component>();
            lines.add(name);
            lines.add(Component.translatable(alive ? "status.veiled.alive" : "status.veiled.dead"));
            lines.addAll(details);
            if (reason != null) lines.add(reason);
            return lines;
        }
    }

    public Notes notes(PlayerGameView view, DiagramInteractionSnapshot interaction, int mouseX, int mouseY) {
        DiagramPlayer hovered = playerAt(mouseX, mouseY);
        if (hovered == null) return null;
        var model = PlayerDiagramTooltip.lines(view, hovered);
        var details = new ArrayList<>(model.subList(2, model.size()).stream().filter(line -> !line.getString().isEmpty()).toList());
        if (SeatAction.nominated(view.meeting(), hovered.player().id())) details.add(DiagramMarkerText.description(
            new DiagramMarker(DiagramMarkerType.NOMINATED, DiagramMarkerSource.PUBLIC_NOMINATION)));

        boolean selectable = false;
        Component reason = null;
        var publicPlayer = !interaction.active() || interaction.readOnly() || interaction.targetSpec().maximumPlayers() == 0 ? null
            : view.players().stream().filter(player -> player.id().equals(hovered.player().id())).findFirst().orElse(null);
        if (publicPlayer != null) {
            var eligibility = ClientTargetEligibility.evaluate(view, interaction.targetSpec(), interaction.nomination(), publicPlayer);
            selectable = eligibility.selectable() && !interaction.pendingSubmission();
            reason = switch (eligibility.block()) {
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
        }
        return new Notes(hovered.player().id(), displayName(view, hovered), hovered.player().alive(),
            List.copyOf(details), selectable, interaction.selected(hovered.player().id()), reason);
    }

    private static Component displayName(PlayerGameView view, DiagramPlayer player) {
        return player.player().id().equals(view.selfId()) ? Component.translatable("gui.veiled.table.you") : Component.literal(player.player().name());
    }

    public void extractFace(GuiGraphicsExtractor graphics, Minecraft minecraft, UUID player, boolean alive, int x, int y, int size) {
        base.face(graphics, minecraft, player, alive, new UiRect(x, y, x + size, y + size), 0xFFFFFFFF);
    }

    public UUID playerIdAt(double mouseX, double mouseY) {
        var player = playerAt(mouseX, mouseY);
        return player == null ? null : player.player().id();
    }

    DiagramPlayer playerAt(double mouseX, double mouseY) {
        if (lastFrame == null) return null;
        DiagramLayout layout = lastFrame.layout();
        PlayerDiagramModel model = lastFrame.model();
        DiagramPlayer best = null;
        double bestDistanceSquared = Double.POSITIVE_INFINITY;
        double hitRadius = Math.min(layout.scaledSize(20), layout.pitch() / 2);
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

}

record PlayerDiagramFrame(DiagramLayout layout, PlayerDiagramModel model) {}
