package net.methanium.veiled.client.screen.inventory;

import java.util.UUID;
import java.util.stream.Collectors;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.presentation.ClientText;
import net.methanium.veiled.client.screen.diagram.PlayerDiagramRenderer;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** The vote on the table: the execution board, the nominee and the viewer's own hand. */
final class MeetingPanel {
    private static final Identifier HAND = Veiled.id("textures/gui/sprites/ui/actions/show_of_hands.png");
    private static final int CREAM = 0xFFF3E3C3, SOFT = 0xFFB9A184, GREEN = 0xFF8EE07A, AMBER = 0xFFFFC44D, RED = 0xFFFF8A7A;
    private static final int TOP = 10, COLUMN = 84;

    private MeetingPanel() {}

    static boolean voting(PlayerGameView view) {
        return view.phase() == MatchPhase.MEETING && view.meeting().currentNominee() != null
            && (view.meeting().state() == MeetingState.NOMINATION_PENDING || view.meeting().state() == MeetingState.VOTING);
    }

    /** Where the execution slots lie while the vote is on the table. */
    static UiRect board(TableRows rows) {
        int center = rows.center() - side(rows), top = rows.title() + TOP + 22;
        return new UiRect(center - COLUMN / 2, top, center + COLUMN / 2, top + 27);
    }
    private static int side(TableRows rows) { return Math.min(112, rows.table().width() * 31 / 100); }

    static void extract(GuiGraphicsExtractor graphics, Minecraft minecraft, TableRows rows, PlayerGameView view, PlayerDiagramRenderer diagram) {
        int center = rows.center(), top = rows.title() + TOP;
        UUID nominee = view.meeting().currentNominee();
        String name = ClientText.playerName(view, nominee);
        boolean voting = view.meeting().state() == MeetingState.VOTING;
        text(graphics, minecraft, Component.translatable(voting ? "gui.veiled.meeting.vote" : "gui.veiled.meeting.nominated", name)
            .withStyle(net.minecraft.ChatFormatting.BOLD), center, top - 2, rows.row(top - 2, 9).width(), CREAM);

        graphics.fill(center - 21, top + 12, center + 21, top + 54, 0xFF0C0703);
        graphics.fill(center - 20, top + 13, center + 20, top + 53, 0xFF8A6238);
        graphics.fill(center - 18, top + 15, center + 18, top + 51, 0xFF20120A);
        boolean alive = view.players().stream().noneMatch(player -> player.id().equals(nominee) && !player.alive());
        diagram.extractFace(graphics, minecraft, nominee, alive, center - 16, top + 17, 32);
        text(graphics, minecraft, Component.literal(name), center, top + 58, 2 * (side(rows) - COLUMN / 2), CREAM);
        var vote = ClientUiState.ownVote(view);
        text(graphics, minecraft, vote.turn() ? Component.translatable("gui.veiled.meeting.turn", ClientUiState.formatDuration(ClientUiState.voteRemainingTicks()))
            : Component.translatable(voting ? "gui.veiled.meeting.clockwise" : "gui.veiled.meeting.soon"), center, top + 72, rows.row(top + 72, 9).width(), vote.turn() ? AMBER : SOFT);

        int left = center - side(rows), right = center + side(rows);
        var board = view.meeting().boardOccupants();
        text(graphics, minecraft, Component.translatable("gui.veiled.table.execution"), left, top + 10, COLUMN, RED);
        text(graphics, minecraft, board.isEmpty() ? Component.translatable("gui.veiled.meeting.nobody")
            : Component.literal(board.stream().map(player -> ClientText.playerName(view, player)).collect(Collectors.joining(", "))), left, top + 51, COLUMN, board.isEmpty() ? SOFT : CREAM);
        if (!board.isEmpty()) text(graphics, minecraft, Component.translatable("gui.veiled.meeting.on_board"), left, top + 61, COLUMN, SOFT);

        text(graphics, minecraft, Component.translatable("gui.veiled.meeting.hand"), right, top + 10, COLUMN, CREAM);
        graphics.blit(RenderPipelines.GUI_TEXTURED, HAND, right - 18, top + 17, 0, 0, 36, 36, 18, 18, 18, 18, vote.yes() ? 0xFFFFFFFF : 0x66FFFFFF);
        text(graphics, minecraft, Component.translatable(vote.yes() ? "gui.veiled.meeting.raised" : "gui.veiled.meeting.lowered"), right, top + 51, COLUMN, vote.yes() ? GREEN : RED);
        if (!view.alive() && view.deadYesVotesRemaining() == 0 && !vote.locked())
            text(graphics, minecraft, Component.translatable("gui.veiled.meeting.no_ghost_votes"), right, top + 61, COLUMN, SOFT);
        else text(graphics, minecraft, vote.locked() ? Component.translatable("gui.veiled.meeting.counted") : Component.translatable(
            vote.yes() ? "gui.veiled.meeting.lower" : "gui.veiled.meeting.raise", VeiledKeyMappings.TOGGLE_HAND.getTranslatedKeyMessage()), right, top + 61, COLUMN, SOFT);
    }

    private static void text(GuiGraphicsExtractor graphics, Minecraft minecraft, Component text, int center, int y, int width, int color) {
        var font = minecraft.font;
        var fitted = font.width(text) <= width ? text : Component.literal(ActionCard.fit(font, text, width));
        graphics.text(font, fitted, center - font.width(fitted) / 2, y, color, true);
    }
}
