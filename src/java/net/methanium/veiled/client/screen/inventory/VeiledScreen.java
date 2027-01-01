package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.network.ClientItemRequestIds;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.inventory.*;
import net.methanium.veiled.client.screen.diagram.DiagramInputAdapter;
import net.methanium.veiled.client.screen.diagram.DiagramInteractionController;
import net.methanium.veiled.client.screen.diagram.PlayerDiagramRenderer;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterScreen;
import net.methanium.veiled.client.screen.book.reference.RoleBookText;

import net.methanium.veiled.client.screen.setup.roster.RolePickerSearch;

import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.screen.inventory.HotbarInventoryScreen;

import java.util.UUID;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.inventory.InventoryMenuKey;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload;
import net.methanium.veiled.network.payload.inventory.PopupActionPayload;
import net.methanium.veiled.client.document.ClientPhysicalDocumentSession;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientNightInput;
import net.methanium.veiled.client.presentation.ClientText;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.game.session.state.MatchPhase;

public final class VeiledScreen
        extends HotbarInventoryScreen<net.methanium.veiled.server.item.inventory.VeiledInventoryMenu> implements LiveVeiledScreen, net.methanium.veiled.client.VeiledScreenInputPolicy {
    @Override public boolean allowMovement() { return !pickingRecipient(); }
    @Override public boolean allowGameplayHotkeys() { return !pickingRecipient(); }
    private static final Identifier BOOK_AND_LETTERS = Identifier.fromNamespaceAndPath("veiled", "ui/book_letters");
    private static final Identifier BOOK_AND_LETTERS_HIGHLIGHTED = Identifier.fromNamespaceAndPath("veiled", "ui/book_letters_highlighted");
    public static boolean isActionSelector(net.minecraft.client.gui.screens.Screen screen) {
        return screen instanceof VeiledActionSelectorScreen;
    }

    private final PlayerDiagramRenderer diagram = new PlayerDiagramRenderer();
    private final DiagramInteractionController interaction = new DiagramInteractionController();
    private final DiagramInputAdapter diagramInput = new DiagramInputAdapter(diagram, interaction);
    private final TablePanel tablePanel = new TablePanel(this, interaction);
    private String selectedPopupAction;
    private final RecipientPicker recipientPicker = new RecipientPicker(this, this::sendPopupAction, () -> selectedPopupAction = null);
    private final ItemPopupPresenter popup = new ItemPopupPresenter();

    // A refresh of the same popup keeps valid selections; a new popup or source starts clean.
    public void popupStateChanged(boolean contextChanged, boolean generationChanged) {
        var definition = popup.definition(menu);
        boolean selectionValid = selectedPopupAction != null && definition != null && definition.cells().stream()
            .anyMatch(cell -> cell instanceof ItemPopupDefinition.PopupCell.Action action
                && action.actionId().equals(selectedPopupAction));
        if (contextChanged || !selectionValid) {
            selectedPopupAction = null;
            recipientPicker.reset();
        }
        if (generationChanged) popup.clearFeedback();
        rebuildWidgets();
    }

    public void popupRejected(UUID sessionId, long generation, String translationKey) {
        if (!menu.matchesPopup(sessionId, generation)) return;
        popup.reject(translationKey);
    }
    public VeiledScreen(net.methanium.veiled.server.item.inventory.VeiledInventoryMenu menu, Player player, Component title) {
        super(
            menu,
            player,
            title
        );
    }

    /** True while the nominee and the viewer's hand lie on the table. */
    public boolean showsMeeting() {
        var view = ClientGameState.view();
        return view != null && tablePanel.meeting() && MeetingPanel.voting(view);
    }

    @Override
    protected void extractVeiledBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        var view = ClientGameState.view();
        if (view != null) {
            diagram.extract(graphics, minecraft, view, screenLayout().diagram(), interaction.snapshot(), tablePanel.picked(),
                showsMeeting() ? MeetingPanel.board(screenLayout().rows()) : null, mouseX, mouseY);
            var viewport = screenLayout().diagram();
            var seating = new UiRect(viewport.left(), viewport.top(), viewport.right(), viewport.bottom());
            UiRect book = !pickingRecipient() && popup.definition(menu) == null
                    && net.methanium.veiled.client.setup.ClientBookReferenceState.viewForMatch(view.matchId()) != null
                ? screenLayout().bookAndLettersButton() : null;
            UiRect target = interaction.activeAbilityId() == null ? null
                : interaction.rolePickerOpen() || interaction.directionPickerOpen() ? screenLayout().actions() : seating;
            net.methanium.veiled.client.onboarding.ClientOnboarding.inventoryAnchors(this, seating, screenLayout().actions(), book, target);
        }
        popup.extract(graphics, font, menu, player, width, height, leftPos, topPos, mouseX, mouseY);
        if (!pickingRecipient() && popup.definition(menu) != null)
            net.methanium.veiled.client.onboarding.OnboardingExposure.itemActionsVisible();
        if (pickingRecipient()) {
            recipientPicker.extract(graphics, width, height);
            if ("send_letter".equals(selectedPopupAction))
                net.methanium.veiled.client.onboarding.OnboardingExposure.participantTopic(this, "document.mail", menu.popupSourceItemId());
        }
        var hoveredStack = hoveredSlot == null ? net.minecraft.world.item.ItemStack.EMPTY : hoveredSlot.getItem();
        if (net.methanium.veiled.item.VeiledItems.kind(hoveredStack.getItem()) == net.methanium.veiled.game.items.item.model.ItemKind.CASSETTE)
            net.methanium.veiled.client.onboarding.OnboardingExposure.participantTopic(this, "camera.development",
                hoveredStack.get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE));
    }

    @Override
    protected void initVeiledWidgets() {
        if (pickingRecipient()) {
            tablePanel.clear();
            recipientPicker.init(selectedPopupAction, width, height);
            return;
        }
        var view = ClientGameState.view();
        if (view != null) interaction.reconcile(view);
        tablePanel.clear();

        VeiledScreenLayout layout = screenLayout();
        UUID referenceMatchId = view == null ? null : view.matchId();
        if (net.methanium.veiled.client.setup.ClientBookReferenceState.viewForMatch(referenceMatchId) != null) {
            addBookAndLettersButton(layout);
        }

        if (view == null) return;

        tablePanel.build(view);
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        var completed = interaction.completed();
        interaction.tick();
        if (completed != interaction.completed() && !pickingRecipient()) rebuildWidgets();
        popup.tick();
    }

    private void addBookAndLettersButton(VeiledScreenLayout layout) {
        UiRect bounds = layout.bookAndLettersButton();
        Component tooltip = Component.translatable("screen.veiled.open_book_and_letters")
            .append("\n").append(Component.translatable("screen.veiled.book_and_letters_hotkey",
                VeiledKeyMappings.OPEN_BOOK_AND_LETTER.getTranslatedKeyMessage()));
        Button button = new Button(bounds.left(), bounds.top(), bounds.width(), bounds.height(), tooltip,
            ignored -> openBookAndLetters(), narration -> narration.get()) {
            @Override
            public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
                boolean highlighted = isHoveredOrFocused();
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED,
                    highlighted ? BOOK_AND_LETTERS_HIGHLIGHTED : BOOK_AND_LETTERS,
                    getX(), getY() - (highlighted ? 1 : 0), getWidth(), getHeight() + (highlighted ? 2 : 0));
            }
        };
        button.setTooltip(Tooltip.create(tooltip));
        addRenderableWidget(button);
    }

    public boolean openBookAndLetters() {
        var view = ClientGameState.view();
        if (pickingRecipient() || net.methanium.veiled.client.setup.ClientBookReferenceState.viewForMatch(view == null ? null : view.matchId()) == null) return false;
        minecraft.gui.setScreen(new BookAndLetterScreen<>(player.containerMenu, player, this));
        return true;
    }

    @Override
    public void refreshFromView() {
        var view = ClientGameState.view();
        if (view != null) interaction.reconcile(view);
        tablePanel.followActiveAction();
        if (pickingRecipient() && recipientPicker.candidatesUnchanged()) return;
        boolean searching = pickingRecipient() && getFocused() == recipientPicker.searchBox();
        rebuildWidgets();
        if (searching) setFocused(recipientPicker.searchBox());
    }

    @Override public void actionRejected(String action) { interaction.actionRejected(action); rebuildWidgets(); }

    private VeiledScreenLayout screenLayout() {
        return VeiledScreenLayout.calculate(width, height);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (pickingRecipient()) {
            for (var child : children()) {
                if (child.mouseClicked(event, doubleClick)) {
                    if (children().contains(child)) setFocused(child);
                    return true;
                }
            }
            return true;
        }
        var definition = popup.definition(menu);
        if (definition != null) {
            ItemPopupLayout layout = popup.layout(menu, player, width, height, definition);
            if ("inspect_item".equals(selectedPopupAction)
                    && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                Slot target = menu.slots.stream().filter(candidate -> candidate.isActive()
                    && candidate.index != menu.popupSourceMenuSlot()
                    && event.x() >= leftPos + candidate.x && event.x() < leftPos + candidate.x + 16
                    && event.y() >= topPos + candidate.y && event.y() < topPos + candidate.y + 16)
                    .findFirst().orElse(null);
                if (target != null) {
                    String instanceId = target.getItem().get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE);
                    Long revision = target.getItem().get(net.methanium.veiled.item.VeiledItems.ITEM_REVISION);
                    if (instanceId != null && revision != null) {
                        try {
                            sendPopupAction("inspect_item", null, UUID.fromString(instanceId), revision);
                            return true;
                        } catch (IllegalArgumentException malformed) {
                            // Cancel inspection and allow ordinary inventory input.
                        }
                    }
                }
                selectedPopupAction = null;
            }
            if (ItemPopupPresenter.containsPopup(layout, event.x(), event.y())) {
                ClientPhysicalDocumentSession.cancelOpening(this);
                int pageDirection = ItemPopupPresenter.popupPageDirection(layout, event.x(), event.y());
                if (pageDirection != 0 && menu.popupPageCount() > 1
                        && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                    int next = menu.popupPage() + pageDirection;
                    if (next >= 0 && next < menu.popupPageCount()) {
                        UUID operation = ClientItemRequestIds.create();
                        UUID popupSession = menu.popupSessionId();
                        long generation = menu.popupGeneration();
                        sendMenuRequest(Family.POPUP_PAGE, operation, (nonce, key) -> new net.methanium.veiled.network.payload
                            .inventory.ChangeItemPopupPagePayload(nonce, operation, key, popupSession, generation, next), result -> {});
                    }
                    return true;
                }
                int cell = ItemPopupPresenter.popupCellAt(layout, event.x(), event.y());
                if (cell >= 0 && definition.cells().get(cell) instanceof ItemPopupDefinition.PopupCell.Action) {
                    String actionId = ((ItemPopupDefinition.PopupCell.Action) definition.cells().get(cell)).actionId();
                    if (actionNeedsRecipient(actionId) || actionId.equals("inspect_item")) {
                        selectedPopupAction = actionId;
                        if (actionNeedsRecipient(actionId)) {
                            recipientPicker.reset();
                            rebuildWidgets();
                            setFocused(recipientPicker.searchBox());
                        }
                    } else {
                        sendPopupAction(actionId, null);
                    }
                    return true;
                }
                selectedPopupAction = null;
                return super.mouseClicked(event, doubleClick);
            }
            selectedPopupAction = null;
        }
        boolean onSeats = screenLayout().isDiagramInteractionPoint(event.x(), event.y()) && getChildAt(event.x(), event.y()).isEmpty();
        if (diagramInput.click(event, onSeats, tablePanel::resetRoles, this::rebuildWidgets)) return true;
        if (onSeats && event.button() == InputConstants.MOUSE_BUTTON_LEFT && tablePanel.pick(diagram.playerIdAt(event.x(), event.y()))) return true;
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    protected boolean handlePopupClick(Slot slot, int menuSlot, int mouseButton, ContainerInput input) {
        if (input != ContainerInput.PICKUP || mouseButton != 1 || slot == null
                || !menu.isPlayerInventorySlot(menuSlot)) return false;
        ClientPhysicalDocumentSession.cancelOpening(this);
        var stack = slot.getItem();
        if (stack.isEmpty() || ItemPopupDefinition.forKind(net.methanium.veiled.item.VeiledItems.kind(stack.getItem())) == null) {
            return false;
        }
        String rawId = stack.get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE);
        if (rawId == null) return true;
        UUID itemId;
        try {
            itemId = UUID.fromString(rawId);
        } catch (IllegalArgumentException malformedIdentity) {
            return true;
        }
        UUID operation = ClientItemRequestIds.create();
        long generation = menu.popupGeneration();
        // Clicking the open source closes it explicitly; opening is never a toggle.
        if (menu.isPopupOpen() && itemId.equals(menu.popupSourceItemId())) {
            UUID popupSession = menu.popupSessionId();
            sendMenuRequest(Family.POPUP_CLOSE, operation, (nonce, key) -> new net.methanium.veiled.network.payload.inventory
                .CloseItemPopupPayload(nonce, operation, key, popupSession, generation), result -> {});
        } else {
            sendMenuRequest(Family.POPUP_OPEN, operation, (nonce, key) -> new net.methanium.veiled.network.payload.inventory
                .SetActiveItemPopupPayload(nonce, operation, key, generation, itemId, menuSlot), result -> {});
        }
        return true;
    }

    @Override
    protected boolean hasClickedOutside(double mouseX, double mouseY, int left, int top) {
        var definition = popup.definition(menu);
        if (definition != null && ItemPopupPresenter.containsPopup(popup.layout(menu, player, width, height, definition), mouseX, mouseY)) return false;
        return super.hasClickedOutside(mouseX, mouseY, left, top);
    }

    private boolean pickingRecipient() {
        return selectedPopupAction != null && actionNeedsRecipient(selectedPopupAction);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!pickingRecipient()) return tablePanel.scrollRoles(vertical) || super.mouseScrolled(x, y, horizontal, vertical);
        recipientPicker.scroll(vertical);
        rebuildWidgets();
        return true;
    }

    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (!pickingRecipient()) return super.keyPressed(event);
        if (event.key() == InputConstants.KEY_ESCAPE) {
            selectedPopupAction = null;
            rebuildWidgets();
            return true;
        }
        if (event.key() == InputConstants.KEY_TAB) return super.keyPressed(event);
        if (getFocused() != null) getFocused().keyPressed(event);
        return true;
    }

    private static boolean actionNeedsRecipient(String actionId) {
        return actionId.equals("make_letter") || actionId.equals("make_contract")
            || actionId.equals("make_will") || actionId.equals("send_letter");
    }

    private void sendPopupAction(String actionId, UUID recipient) {
        sendPopupAction(actionId, recipient, null, -1);
    }

    private void sendPopupAction(String actionId, UUID recipient, UUID targetItemId, long targetRevision) {
        var action = PopupActionPayload.Action.fromId(actionId);
        if (menu.popupSessionId() == null || action == null) return;
        UUID requestId = ClientItemRequestIds.create();
        ClientPhysicalDocumentSession.cancelOpening(this);
        if (actionId.equals("read_document")
                && !ClientPhysicalDocumentSession.opening(requestId, menu.popupSourceItemId(), this)) return;
        UUID popupSession = menu.popupSessionId();
        long generation = menu.popupGeneration();
        var submission = sendMenuRequest(Family.POPUP_ACTION, requestId, (nonce, key) -> new PopupActionPayload(nonce, key, popupSession,
            generation, requestId, action, recipient, targetItemId, targetRevision), result -> {
                // The result completes transport state; it is shown only while this screen still owns the menu.
                if (result.messageKey() == null || result.status() == InventoryOperationResultPayload.Status.COMPLETED
                        || net.minecraft.client.Minecraft.getInstance().gui.screen() != this) return;
                if (menu.matchesPopup(popupSession, generation)) popup.reject(result.messageKey());
                else net.methanium.veiled.client.hud.ClientUiState.showPopup(Component.translatable(result.messageKey()), 60);
            });
        if (!submission.submitted()) {
            ClientPhysicalDocumentSession.cancelOpening(this);
        } else if (actionId.equals("open_notebook") && menu.popupSourceItemId() != null) {
            net.methanium.veiled.client.notebook.ClientNotebookSession.opening(requestId, menu.popupSourceItemId(), this);
        }
        selectedPopupAction = null;
    }

    private net.methanium.veiled.client.network.ClientParticipantRequests.Submission sendMenuRequest(Family family, UUID operation,
            java.util.function.BiFunction<UUID, InventoryMenuKey, net.minecraft.network.protocol.common.custom.CustomPacketPayload> payload,
            java.util.function.Consumer<InventoryOperationResultPayload> completed) {
        var view = ClientGameState.view();
        UUID nonce = net.methanium.veiled.client.network.ClientGameplayOutbox.nonce();
        var key = view == null ? null : menu.menuKey(view.matchId());
        if (nonce == null || key == null)
            return net.methanium.veiled.client.network.ClientParticipantRequests.Submission.UNAVAILABLE;
        return net.methanium.veiled.client.network.ClientParticipantRequests.send(family, new RequestDeferredPayload.Context.Menu(key),
            operation, payload.apply(nonce, key), completed, () -> {});
    }

    @Override
    public void removed() {
        ClientPhysicalDocumentSession.cancelOpening(this);
        net.methanium.veiled.client.notebook.ClientNotebookSession.cancelOpening(this);
        super.removed();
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
        if (pickingRecipient()) return;
        if (interaction.pendingSubmission())
            net.methanium.veiled.client.onboarding.OnboardingExposure.participantTopic(this, "ability.pending", interaction.activeAbilityId());
        net.methanium.veiled.client.onboarding.ClientOnboarding.navigationAnchor(this,
            popup.definition(menu) == null ? tablePanel.selectorButton() : null);
        net.methanium.veiled.client.onboarding.ClientOnboarding.actionControlsVisible(interaction, tablePanel.guidanceTopics(),
            tablePanel.visibleAbility(), tablePanel.visiblePrompt(), tablePanel.limitedHandles());
        var view = ClientGameState.view();
        if (view != null) net.methanium.veiled.client.hud.VeiledHud.renderTableStatus(graphics, view, showsMeeting());
        renderSummary(graphics);
        if (view != null) {
            // A button's own tooltip runs off the screen when the description is long.
            if (getChildAt(mouseX, mouseY).orElse(null) instanceof ActionButton button && button.details() != null)
                graphics.setTooltipForNextFrame(font, font.split(button.details(), 230),
                    net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner.INSTANCE, mouseX, mouseY, true);
            var notes = showsMeeting() ? null : diagram.notes(view, interaction.snapshot(), mouseX, mouseY);
            if (tablePanel.render(graphics, mouseX, mouseY, diagram, notes))
                graphics.setTooltipForNextFrame(font, notes.lines().stream().map(Component::getVisualOrderText).toList(),
                    (screenWidth, screenHeight, x, y, tooltipWidth, tooltipHeight) -> besideTable(new org.joml.Vector2i(
                        net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner.INSTANCE
                            .positionTooltip(screenWidth, screenHeight, x, y, tooltipWidth, tooltipHeight)), tooltipWidth, tooltipHeight),
                    mouseX, mouseY, false);
        }
    }

    /** Moves a seat's tooltip above or below the question and its buttons where the window has room. */
    private org.joml.Vector2ic besideTable(org.joml.Vector2i position, int tooltipWidth, int tooltipHeight) {
        var actions = screenLayout().actions();
        int middle = (actions.left() + actions.right()) / 2, side = Math.min(actions.width(), 230) / 2 + 4;
        boolean covers = position.x < middle + side && position.x + tooltipWidth > middle - side
            && position.y < actions.bottom() + 4 && position.y + tooltipHeight > actions.top() - 4;
        if (!interaction.active() || screenLayout().compact() || !covers) return position;

        int above = actions.top() - 4 - tooltipHeight, below = actions.bottom() + 4;
        boolean upper = position.y + tooltipHeight / 2 < (actions.top() + actions.bottom()) / 2;
        if (above >= 4 && (upper || below + tooltipHeight > height - 4)) position.y = above;
        else if (below + tooltipHeight <= height - 4) position.y = below;
        return position;
    }

    <T extends net.minecraft.client.gui.components.AbstractWidget> T addTableWidget(T widget) { return addRenderableWidget(widget); }
    void rebuildTableWidgets() { rebuildWidgets(); }
    VeiledScreenLayout tableLayout() { return screenLayout(); }
    net.minecraft.client.Minecraft tableMinecraft() { return minecraft; }
    net.minecraft.client.gui.Font tableFont() { return font; }
    void focusTable(net.minecraft.client.gui.components.events.GuiEventListener child) { setFocused(child); }

    private void renderSummary(
        GuiGraphicsExtractor graphics
    ) {
        var view = ClientGameState.view();
        if (view == null || view.alive()) return;
        int statusY = height - 32;
        graphics.text(font, ClientText.count(view.deadYesVotesRemaining(), "screen.veiled.ghost_votes_remaining"),
            12, statusY - font.lineHeight - 3, 0xFFAAAAAA, false);
        graphics.text(font, Component.translatable("status.veiled.dead"), 12, statusY, 0xFFFF5555, false);
    }

}
