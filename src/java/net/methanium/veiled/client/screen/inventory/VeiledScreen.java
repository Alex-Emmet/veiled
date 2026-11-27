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
    private final VeiledActionRail actionRail = new VeiledActionRail(this, interaction, this::resetRolePickerState);
    private int rolePickerPage;
    private String rolePickerSearch = "";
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

    @Override
    protected void extractVeiledBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        var view = ClientGameState.view();
        if (view != null) {
            diagram.extract(graphics, minecraft, view, screenLayout().diagram(), interaction.snapshot(), mouseX, mouseY);
            var viewport = screenLayout().diagram();
            var seating = new UiRect(viewport.left(), viewport.top(), viewport.right(), viewport.bottom());
            UiRect book = !pickingRecipient() && popup.definition(menu) == null
                    && net.methanium.veiled.client.setup.ClientBookReferenceState.viewForMatch(view.matchId()) != null
                ? screenLayout().bookAndLettersButton() : null;
            UiRect target = interaction.activeAbilityId() == null ? null
                : interaction.rolePickerOpen() || interaction.directionPickerOpen() ? screenLayout().rolePicker() : seating;
            net.methanium.veiled.client.onboarding.ClientOnboarding.inventoryAnchors(this, seating, screenLayout().actionRail(), book, target);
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
            actionRail.clear();
            recipientPicker.init(selectedPopupAction, width, height);
            return;
        }
        var view = ClientGameState.view();
        if (view != null) interaction.reconcile(view);
        actionRail.clear();

        VeiledScreenLayout layout = screenLayout();
        UUID referenceMatchId = view == null ? null : view.matchId();
        if (net.methanium.veiled.client.setup.ClientBookReferenceState.viewForMatch(referenceMatchId) != null) {
            addBookAndLettersButton(layout);
        }

        if (view == null) return;

        UiRect actionRail = layout.actionRail();
        this.actionRail.build(actionRail, view);

        if (interaction.directionPickerOpen()) {
            UiRect picker = screenLayout().rolePicker();
            Button clockwise = Button.builder(Component.translatable("gui.veiled.direction.clockwise"), ignored -> {
                interaction.chooseDirection(net.methanium.veiled.game.mechanics.ability.target.SeatDirection.CLOCKWISE); rebuildWidgets();
            }).bounds(picker.left(), picker.top(), picker.width(), 20).build();
            clockwise.setTooltip(Tooltip.create(Component.translatable("tooltip.veiled.direction.clockwise")));
            addRenderableWidget(clockwise);
            Button counterclockwise = Button.builder(Component.translatable("gui.veiled.direction.counterclockwise"), ignored -> {
                interaction.chooseDirection(net.methanium.veiled.game.mechanics.ability.target.SeatDirection.COUNTERCLOCKWISE); rebuildWidgets();
            }).bounds(picker.left(), picker.top() + 24, picker.width(), 20).build();
            counterclockwise.setTooltip(Tooltip.create(Component.translatable("tooltip.veiled.direction.counterclockwise")));
            addRenderableWidget(counterclockwise);
        }

        if (interaction.rolePickerOpen()) {
            boolean hereticSelection = view.abilities().stream().anyMatch(ability ->
                ability.instanceId().equals(interaction.activeAbilityId()) && ability.id().equals("heretic_name_role"));
            var activeSpec = interaction.targetSpec();
            var allowedRoles = activeSpec == null ? null : activeSpec.allowedRoleIds();
            var reference = net.methanium.veiled.client.setup.ClientBookReferenceState.viewForMatch(view.matchId());
            var availableRoles = (reference == null ? java.util.stream.Stream.<String>empty() : reference.availableRoleIds().stream())
                .filter(roleId -> allowedRoles == null || allowedRoles.contains(roleId))
                .map(roleId -> net.methanium.veiled.client.setup.ClientBookReferenceState.role(view.matchId(), roleId))
                .flatMap(java.util.Optional::stream)
                .filter(role -> !hereticSelection || !role.team().equals("BAD"))
                .toList();
            var candidates = RolePickerSearch.filter(availableRoles, rolePickerSearch,
                role -> Component.translatable(role.name()).getString());
            UiRect picker = screenLayout().rolePicker();
            EditBox search = new EditBox(font, picker.left(), picker.top(), picker.width(), 18,
                Component.translatable("gui.veiled.role_search"));
            search.setHint(Component.translatable("gui.veiled.role_search"));
            search.setValue(rolePickerSearch);
            addRenderableWidget(search);
            search.setResponder(value -> {
                if (value.equals(rolePickerSearch)) return;
                rolePickerSearch = value;
                rolePickerPage = 0;
                int cursor = search.getCursorPosition();
                rebuildWidgets();
                if (getFocused() instanceof EditBox box) box.setCursorPosition(Math.min(cursor, box.getValue().length()));
            });
            int rowHeight = 20;
            int buttonHeight = 18;
            int pageSize = Math.max(1, (picker.height() - 64) / rowHeight);
            int pages = Math.max(1, (candidates.size() + pageSize - 1) / pageSize);
            rolePickerPage = Math.max(0, Math.min(rolePickerPage, pages - 1));
            int start = rolePickerPage * pageSize;
            int y = picker.top() + 22;
            for (int roleIndex = start; roleIndex < Math.min(candidates.size(), start + pageSize); roleIndex++) {
                var role = candidates.get(roleIndex);
                int roleY = y;
                UUID rolePlayer = interaction.rolePlayer();
                String selectedRole = rolePlayer == null ? null : interaction.guessedRole(rolePlayer);
                Component label = role.id().equals(selectedRole)
                    ? Component.literal("✓ ").append(net.methanium.veiled.client.presentation.VeiledRoleText.roleName(role))
                    : net.methanium.veiled.client.presentation.VeiledRoleText.roleName(role);
                Button roleButton = Button.builder(label, ignored -> {
                    interaction.chooseRole(role.id()); rebuildWidgets();
                }).bounds(picker.left(), roleY, picker.width(), buttonHeight).build();
                roleButton.setTooltip(Tooltip.create(
                    net.methanium.veiled.client.presentation.VeiledRoleText.roleName(role).copy()
                        .append(Component.literal("\n"))
                        .append(net.methanium.veiled.client.presentation.VeiledRoleText.archetype(role))
                        .append(Component.literal(" · "))
                        .append(net.methanium.veiled.client.presentation.VeiledRoleText.team(role))
                        .append(Component.literal("\n"))
                        .append(RoleBookText.translated(role.ability()))
                ));
                addRenderableWidget(roleButton);
                y += rowHeight;
            }
            UUID rolePlayer = interaction.rolePlayer();
            if (rolePlayer != null && interaction.hasGuess(rolePlayer)) addRenderableWidget(Button.builder(
                Component.translatable("gui.veiled.remove_guess"), ignored -> { interaction.removeGuess(rolePlayer); rebuildWidgets(); })
                .bounds(picker.left(), picker.bottom() - 40, picker.width(), 18).build());
            int footerY = picker.bottom() - 20;
            if (rolePickerPage > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored -> {
                rolePickerPage--; rebuildWidgets();
            }).bounds(picker.left(), footerY, 60, 18).build());
            if (rolePickerPage + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored -> {
                rolePickerPage++; rebuildWidgets();
            }).bounds(picker.right() - 60, footerY, 60, 18).build());
            setFocused(search);
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        interaction.tick();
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

    private void resetRolePickerState() { rolePickerPage = 0; rolePickerSearch = ""; }

    @Override
    public void refreshFromView() {
        var view = ClientGameState.view();
        if (view != null) interaction.reconcile(view);
        actionRail.followActiveAction();
        if (pickingRecipient() && recipientPicker.candidatesUnchanged()) return;
        boolean searching = pickingRecipient() && getFocused() == recipientPicker.searchBox();
        rebuildWidgets();
        if (searching) setFocused(recipientPicker.searchBox());
    }

    @Override public void actionRejected(String action) { interaction.actionRejected(action); rebuildWidgets(); }

    private VeiledScreenLayout screenLayout() {
        return VeiledScreenLayout.calculate(width, height, interaction.rolePickerOpen() || interaction.directionPickerOpen());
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
        if (screenLayout().actionRail().contains(event.x(), event.y())) {
            return super.mouseClicked(event, doubleClick);
        }
        if (diagramInput.click(event, screenLayout().isDiagramInteractionPoint(event.x(), event.y()), () -> { rolePickerPage = 0; }, this::rebuildWidgets)) return true;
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
        if (!pickingRecipient()) return super.mouseScrolled(x, y, horizontal, vertical);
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
        actionRail.render(graphics, mouseX, mouseY);
        if (interaction.pendingSubmission())
            net.methanium.veiled.client.onboarding.OnboardingExposure.participantTopic(this, "ability.pending", interaction.activeAbilityId());
        net.methanium.veiled.client.onboarding.ClientOnboarding.navigationAnchor(this,
            popup.definition(menu) == null ? actionRail.selectorButton() : null);
        net.methanium.veiled.client.onboarding.ClientOnboarding.actionControlsVisible(interaction, actionRail.guidanceTopics(),
            actionRail.visibleAbility(), actionRail.visiblePrompt(), actionRail.limitedHandles());
        var view = ClientGameState.view();
        if (view != null && view.phase() == MatchPhase.NIGHT_SELECTION) {
            long remaining = ClientNightInput.from(view).total();
            if (remaining > 0) {
                Component label = Component.translatable("hud.veiled.decisions_remaining", remaining);
                graphics.text(font, label, width / 2 - font.width(label) / 2, 12, 0xFFFFFFAA, true);
            }
        }
        renderSummary(graphics);
        if (view != null) diagram.extractTooltip(graphics, minecraft, view, interaction.snapshot(), mouseX, mouseY);
    }

    <T extends net.minecraft.client.gui.components.AbstractWidget> T addRailWidget(T widget) { return addRenderableWidget(widget); }
    void rebuildRailWidgets() { rebuildWidgets(); }
    VeiledScreenLayout railLayout() { return screenLayout(); }
    net.minecraft.client.Minecraft railMinecraft() { return minecraft; }
    net.minecraft.client.gui.Font railFont() { return font; }
    void focusPicker(net.minecraft.client.gui.components.events.GuiEventListener child) { setFocused(child); }

    private void renderSummary(
        GuiGraphicsExtractor graphics
    ) {
        var view = ClientGameState.view();
        if (view == null) return;
        int statusY = height - 32;
        if (!view.alive()) {
            graphics.text(font, ClientText.count(view.deadYesVotesRemaining(), "screen.veiled.ghost_votes_remaining"),
                12, statusY - font.lineHeight - 3, 0xFFAAAAAA, false);
        }
        graphics.text(
            font,
            Component.translatable(view.alive() ? "status.veiled.alive" : "status.veiled.dead"),
            12,
            statusY,
            view.alive() ? 0xFF55FF55 : 0xFFFF5555,
            false
        );
    }

}
