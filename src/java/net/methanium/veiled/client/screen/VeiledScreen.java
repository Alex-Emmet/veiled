package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientNightInput;
import net.methanium.veiled.client.ClientText;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.action.NightDecisionState;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.network.view.AbilityView;
import net.methanium.veiled.network.view.PendingPromptView;

public final class VeiledScreen
        extends HotbarInventoryScreen<net.methanium.veiled.server.item.VeiledInventoryMenu> implements LiveVeiledScreen, net.methanium.veiled.client.VeiledScreenInputPolicy {
    @Override public boolean allowMovement() { return !pickingRecipient(); }
    @Override public boolean allowGameplayHotkeys() { return !pickingRecipient(); }
    private static final Identifier BOOK_AND_LETTERS = Identifier.fromNamespaceAndPath("veiled", "ui/book_letters");
    private static final Identifier BOOK_AND_LETTERS_HIGHLIGHTED = Identifier.fromNamespaceAndPath("veiled", "ui/book_letters_highlighted");
    private final PlayerDiagramRenderer diagram = new PlayerDiagramRenderer();
    private final DiagramInteractionController interaction = new DiagramInteractionController();
    private final List<ActionBarSlot> actionBarSlots = new ArrayList<>();
    private int rolePickerPage;
    private int actionPage;
    private boolean followActiveAction;
    private String rolePickerSearch = "";
    private String selectedPopupAction;
    private UUID selectedRecipient;
    private String recipientSearch = "";
    private int recipientPage;
    private EditBox recipientSearchBox;
    private java.util.Map<UUID, String> recipientCandidates = java.util.Map.of();
    private Component popupFeedback;
    private int popupFeedbackTicks;

    public void popupStateChanged() {
        selectedPopupAction = null;
        popupFeedback = null;
        popupFeedbackTicks = 0;
        selectedRecipient = null;
        rebuildWidgets();
    }

    public void popupRejected(UUID sessionId, long generation, String translationKey) {
        if (!menu.matchesPopup(sessionId, generation)) return;
        popupFeedback = Component.translatable(translationKey);
        popupFeedbackTicks = Math.toIntExact(net.methanium.veiled.config.VeiledTicks.seconds(3));
    }
    public VeiledScreen(net.methanium.veiled.server.item.VeiledInventoryMenu menu, Player player, Component title) {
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
        }
        var definition = popupDefinition();
        if (definition == null) return;
        ItemPopupLayout layout = popupLayout(definition);
        positionPopupSlots(layout, definition);
        List<Boolean> emptyStorageCells = new ArrayList<>();
        for (var cell : definition.cells()) {
            if (cell instanceof ItemPopupDefinition.PopupCell.Storage) {
                emptyStorageCells.add(menu.popupSlot(emptyStorageCells.size()).getItem().isEmpty());
            }
        }
        ItemPopupRenderer.extract(graphics, layout, definition, emptyStorageCells);
        if (menu instanceof net.methanium.veiled.server.item.VeiledInventoryMenu veiledMenu) {
            ItemPopupRenderer.extractCameraTooltip(graphics, layout, definition, veiledMenu, mouseX, mouseY);
        }
        if (definition.itemKind() == net.methanium.veiled.game.item.ItemKind.DOCUMENT_FOLDER) {
            graphics.text(font, Component.literal("‹"), layout.x() - 9, layout.y() + 7, 0xFFFFFFFF, false);
            graphics.text(font, Component.literal("›"), layout.x() + layout.width() + 2,
                layout.y() + 7, 0xFFFFFFFF, false);
            Component page = Component.translatable("screen.veiled.folder.page", menu.popupPage() + 1, 5);
            graphics.text(font, page, layout.x() + (layout.width() - font.width(page)) / 2,
                layout.y() - font.lineHeight - 1, 0xFFE4D7BA, true);
        }
        if (popupFeedback != null && popupFeedbackTicks > 0) {
            int availableWidth = Math.max(1, Math.min(200, width - 16));
            var lines = font.split(popupFeedback, availableWidth);
            int textX = Math.max(8, Math.min(layout.x(), width - availableWidth - 8));
            int textY = layout.y() - lines.size() * font.lineHeight - 4;
            if (definition.itemKind() == net.methanium.veiled.game.item.ItemKind.DOCUMENT_FOLDER) {
                textY -= font.lineHeight + 2;
            }
            if (textY < 4) textY = layout.y() + 26;
            for (var line : lines) {
                graphics.text(font, line, textX, textY, 0xFFFFAA66, true);
                textY += font.lineHeight;
            }
        }
        if (pickingRecipient()) {
            int w = Math.min(300, width - 16), x = (width - w) / 2;
            graphics.fill(x - 4, 6, x + w + 4, recipientBottom() + 4, 0xF0302A22);
            graphics.centeredText(font, Component.translatable("screen.veiled.recipient." + selectedPopupAction),
                width / 2, 12, 0xFFF2E8D2);
            int matches = filteredRecipients().size();
            graphics.centeredText(font, Component.translatable("screen.veiled.recipient.page", recipientPage + 1,
                Math.max(1, (matches + recipientRows() - 1) / recipientRows())), width / 2, recipientBottom() - 58, 0xFFF2E8D2);
            if (matches == 0) graphics.centeredText(font, Component.translatable("screen.veiled.recipient.empty"),
                width / 2, 56, 0xFFF2E8D2);
        }
    }

    @Override
    protected void initVeiledWidgets() {
        if (pickingRecipient()) {
            initRecipientPicker();
            return;
        }
        var view = ClientGameState.view();
        actionBarSlots.clear();

        VeiledScreenLayout layout = screenLayout();
        UUID referenceMatchId = view == null ? null : view.matchId();
        if (net.methanium.veiled.client.ClientBookReferenceState.viewForMatch(referenceMatchId) != null) {
            addBookAndLettersButton(layout);
        }

        if (view == null) return;

        UiRect actionRail = layout.actionRail();
        List<ActionBarEntry> entries = actionBarEntries(view);
        buildActionRail(actionRail, entries);
        if (view.nightResponse().required()) {
            boolean complete = view.abilities().stream().noneMatch(ability -> ability.nightDecisionState() == NightDecisionState.UNRESOLVED);
            var confirm = addRenderableWidget(Button.builder(Component.translatable(view.nightResponse().confirmed()
                ? "gui.veiled.night_confirmed" : "gui.veiled.confirm_night_choices"), ignored ->
                    net.methanium.veiled.client.VeiledClientActions.confirmNightResponse())
                .bounds(width / 2, 12, Math.max(1, Math.min(180, width / 2 - 8)), 20).build());
            confirm.active = complete && !view.nightResponse().confirmed();
        }

        if (interaction.directionPickerOpen()) {
            UiRect picker = screenLayout().rolePicker();
            Button clockwise = Button.builder(Component.translatable("gui.veiled.direction.clockwise"), ignored -> {
                interaction.chooseDirection(net.methanium.veiled.game.ability.SeatDirection.CLOCKWISE); rebuildWidgets();
            }).bounds(picker.left(), picker.top(), picker.width(), 20).build();
            clockwise.setTooltip(Tooltip.create(Component.translatable("tooltip.veiled.direction.clockwise")));
            addRenderableWidget(clockwise);
            Button counterclockwise = Button.builder(Component.translatable("gui.veiled.direction.counterclockwise"), ignored -> {
                interaction.chooseDirection(net.methanium.veiled.game.ability.SeatDirection.COUNTERCLOCKWISE); rebuildWidgets();
            }).bounds(picker.left(), picker.top() + 24, picker.width(), 20).build();
            counterclockwise.setTooltip(Tooltip.create(Component.translatable("tooltip.veiled.direction.counterclockwise")));
            addRenderableWidget(counterclockwise);
        }

        if (interaction.rolePickerOpen()) {
            boolean hereticSelection = view.abilities().stream().anyMatch(ability ->
                ability.instanceId().equals(interaction.activeAbilityId()) && ability.id().equals("heretic_name_role"));
            var reference = net.methanium.veiled.client.ClientBookReferenceState.viewForMatch(view.matchId());
            var availableRoles = (reference == null ? java.util.stream.Stream.<String>empty() : reference.availableRoleIds().stream())
                .map(roleId -> net.methanium.veiled.client.ClientBookReferenceState.role(view.matchId(), roleId))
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
                    ? Component.literal("✓ ").append(net.methanium.veiled.client.VeiledRoleText.roleName(role))
                    : net.methanium.veiled.client.VeiledRoleText.roleName(role);
                Button roleButton = Button.builder(label, ignored -> {
                    interaction.chooseRole(role.id()); rebuildWidgets();
                }).bounds(picker.left(), roleY, picker.width(), buttonHeight).build();
                roleButton.setTooltip(Tooltip.create(
                    net.methanium.veiled.client.VeiledRoleText.roleName(role).copy()
                        .append(Component.literal("\n"))
                        .append(net.methanium.veiled.client.VeiledRoleText.archetype(role))
                        .append(Component.literal(" · "))
                        .append(net.methanium.veiled.client.VeiledRoleText.team(role))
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
        if (popupFeedbackTicks > 0 && --popupFeedbackTicks == 0) popupFeedback = null;
    }

    private void addBookAndLettersButton(VeiledScreenLayout layout) {
        UiRect bounds = layout.bookAndLettersButton();
        Component tooltip = Component.translatable("screen.veiled.open_book_and_letters")
            .append("\n").append(Component.translatable("screen.veiled.book_and_letters_hotkey",
                VeiledKeyMappings.OPEN_BOOK_AND_LETTER.getTranslatedKeyMessage()));
        Button button = new Button(bounds.left(), bounds.top(), bounds.width(), bounds.height(), tooltip,
            ignored -> minecraft.gui.setScreen(new BookAndLetterScreen(player, this)), narration -> narration.get()) {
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

    private void buildActionRail(UiRect rail, List<ActionBarEntry> entries) {
        if (screenLayout().compact()) {
            if (!entries.isEmpty() || interaction.active()) addSelectorButton(rail, true);
            return;
        }
        var context = contextControls();
        boolean compactContext = !VeiledActionLayout.contextFits(rail, context.size())
            || VeiledActionLayout.contextTop(rail, context.size()) - rail.top() < 26;
        int count = compactContext && !context.isEmpty() ? 1 : context.size();
        var grid = VeiledActionLayout.calculateGrid(rail, count);
        if (grid.pageSize() == 0 && (count > 0 && VeiledActionLayout.contextTop(rail, count) < rail.top() + 26)) {
            addSelectorButton(new UiRect(rail.left(), Math.max(0, rail.top()), rail.right(), Math.max(0, rail.top()) + 20), true);
            return;
        }
        if (compactContext && !context.isEmpty()) {
            addSelectorButton(VeiledActionLayout.contextSlot(rail, 1, 0), true);
        } else {
            for (int i = 0; i < context.size(); i++) {
                var control = context.get(i);
                var bounds = VeiledActionLayout.contextSlot(rail, count, i);
                var button = addRenderableWidget(Button.builder(control.label(), ignored -> control.action().run())
                    .bounds(bounds.left(), bounds.top(), bounds.width(), bounds.height()).build());
                button.active = control.enabled();
                button.setTooltip(Tooltip.create(control.tooltip()));
            }
        }
        if (entries.isEmpty()) return;
        if (grid.pageSize() == 0) {
            addSelectorButton(new UiRect(rail.left(), rail.top(), rail.right(), rail.top() + 20), false);
            return;
        }
        var groups = entries.stream().map(entry -> ActionButtonGroup.from(entry, interaction, isActiveEntry(entry))).toList();
        var paginated = VeiledActionLayout.paginate(groups, grid.bounds().height(), ActionButtonGroup::height);
        if (paginated.isEmpty()) {
            addSelectorButton(new UiRect(rail.left(), rail.top(), rail.right(), rail.top() + 20), false);
            return;
        }
        int pages = paginated.size();
        if (followActiveAction) {
            for (int i = 0; i < pages; i++) {
                if (paginated.get(i).stream().anyMatch(group -> isActiveEntry(group.entry()))) actionPage = i;
            }
            followActiveAction = false;
        }
        actionPage = Math.clamp(actionPage, 0, pages - 1);
        var visible = paginated.get(actionPage);
        for (int i = 0; i < visible.size(); i++) {
            var group = visible.get(i);
            for (int j = 0; j < group.buttons().size(); j++) {
                var spec = group.buttons().get(j);
                var bounds = VeiledActionLayout.groupButtonSlot(grid.bounds(), visible, i, j);
                var button = addRenderableWidget(new ActionButton(bounds, spec,
                    ignored -> operate(group.entry(), spec.operation())));
                button.setTooltip(Tooltip.create(buttonTooltip(group.entry(), spec)));
            }
            var first = VeiledActionLayout.groupButtonSlot(grid.bounds(), visible, i, 0);
            actionBarSlots.add(new ActionBarSlot(group.entry(),
                new UiRect(first.left(), first.top(), first.right(), first.top() + group.height())));
        }
        if (pages > 1) {
            int y = grid.bounds().bottom();
            var previous = addRenderableWidget(Button.builder(Component.literal("‹"), ignored -> { actionPage--; rebuildWidgets(); })
                .bounds(rail.left(), y, rail.width() / 2 - 1, 20).build());
            previous.active = actionPage > 0;
            var next = addRenderableWidget(Button.builder(Component.literal("›"), ignored -> { actionPage++; rebuildWidgets(); })
                .bounds(rail.left() + rail.width() / 2 + 1, y, rail.width() / 2 - 1, 20).build());
            next.active = actionPage + 1 < pages;
            var tooltip = Tooltip.create(Component.translatable("gui.veiled.action_page", actionPage + 1, pages));
            previous.setTooltip(tooltip);
            next.setTooltip(tooltip);
        }
    }

    private void addSelectorButton(UiRect bounds, boolean includeContext) {
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.actions"), ignored ->
            minecraft.gui.setScreen(new VeiledActionSelectorScreen(this, () -> selectorControls(includeContext))))
            .bounds(bounds.left(), bounds.top(), bounds.width(), bounds.height()).build());
    }

    private List<List<VeiledActionSelectorScreen.Control>> selectorControls(boolean includeContext) {
        var controls = new ArrayList<List<VeiledActionSelectorScreen.Control>>();
        var view = ClientGameState.view();
        if (view != null) for (var entry : actionBarEntries(view)) controls.add(
            ActionButtonGroup.from(entry, interaction, isActiveEntry(entry)).buttons().stream()
            .map(spec -> new VeiledActionSelectorScreen.Control(spec.narration(), buttonTooltip(entry, spec),
                spec.enabled(), () -> operate(entry, spec.operation()))).toList());
        if (includeContext) for (var control : contextControls()) controls.add(List.of(control));
        else if (view != null) for (var control : observedControls(view)) controls.add(List.of(control));
        return controls;
    }

    private List<VeiledActionSelectorScreen.Control> observedControls(net.methanium.veiled.network.view.PlayerGameView view) {
        var controls = new ArrayList<VeiledActionSelectorScreen.Control>();
        for (var choice : view.observedLunaticDecisions()) {
            var summary = LunaticDecisionText.summary(view, choice);
            controls.add(new VeiledActionSelectorScreen.Control(summary, summary, false, () -> {}));
        }
        return controls;
    }

    private Component buttonTooltip(ActionBarEntry entry, ActionButtonSpec spec) {
        return spec.narration().copy().append("\n").append(actionTooltip(entry));
    }

    private void operate(ActionBarEntry entry, ActionButtonOperation operation) {
        if (!entry.interactive() || interaction.pendingSubmission()) return;
        if (operation == ActionButtonOperation.USE) { activate(entry); return; }
        if (!isActiveEntry(entry)) {
            resetRolePickerState();
            switch (entry) {
                case AbilityActionBarEntry ability -> interaction.activate(ability.ability(), false);
                case PromptActionBarEntry prompt -> interaction.activate(prompt.prompt(), false);
                default -> { return; }
            }
        }
        switch (operation) {
            case CONFIRM -> interaction.submitDraft();
            case PASS -> interaction.pass();
            case CHARGE -> interaction.charge();
            case USE -> { }
        }
        followActiveAction = true;
        rebuildWidgets();
    }

    private List<VeiledActionSelectorScreen.Control> contextControls() {
        var controls = new ArrayList<VeiledActionSelectorScreen.Control>();
        var view = ClientGameState.view();
        if (view == null) return controls;
        controls.addAll(observedControls(view));
        if (!interaction.active()) return controls;
        controls.add(new VeiledActionSelectorScreen.Control(Component.translatable("gui.veiled.cancel"),
            Component.translatable("tooltip.veiled.action.cancel"), !interaction.pendingSubmission(),
            () -> { interaction.cancel(); rebuildWidgets(); }));
        return controls;
    }

    private List<ActionBarEntry> actionBarEntries(net.methanium.veiled.network.view.PlayerGameView view) {
        List<ActionBarEntry> result = new ArrayList<>();
        view.abilities().stream().filter(AbilityView::manual)
            .filter(ability -> ability.availableNow() || ability.selectedTarget() != null
                || ability.nightDecisionState() == NightDecisionState.PASSED
                || ability.nightDecisionState() == NightDecisionState.UNRESOLVED)
            .map(AbilityActionBarEntry::new).forEach(result::add);
        view.prompts().stream().filter(PendingPromptView::canAnswer)
            .map(PromptActionBarEntry::new).forEach(result::add);
        if (view.nomination().available()) result.add(new NominationActionBarEntry(view.nomination()));
        if (view.earlyEndVote().canCall()) result.add(new EarlyEndActionBarEntry());
        result.sort(java.util.Comparator.comparingInt(entry -> switch (entry.visualState()) {
            case BLOCKING_PROMPT -> 0;
            case UNRESOLVED -> 1;
            case AVAILABLE -> 2;
            case SELECTED -> 3;
            case PASSED -> 4;
        }));
        return List.copyOf(result);
    }

    private void activate(ActionBarEntry entry) {
        if (!entry.interactive() || interaction.pendingSubmission()) return;
        followActiveAction = true;
        switch (entry) {
            case AbilityActionBarEntry ability -> { resetRolePickerState(); interaction.useAbility(ability.ability()); }
            case PromptActionBarEntry prompt -> {
                if (isActiveEntry(entry) && (entry.targetSpec().kind() == TargetInputKind.PLAYER_LIST
                        || entry.targetSpec().kind() == TargetInputKind.GUESS_LIST)) interaction.submitDraft();
                else { resetRolePickerState(); interaction.activate(prompt.prompt()); }
            }
            case NominationActionBarEntry nomination -> { resetRolePickerState(); interaction.activateNomination(nomination.targetSpec()); }
            case EarlyEndActionBarEntry ignored -> interaction.callEarlyEnd();
        }
        rebuildWidgets();
    }

    private void resetRolePickerState() {
        rolePickerPage = 0;
        rolePickerSearch = "";
    }

    private Component actionTooltip(ActionBarEntry entry) {
        var text = entry.name().copy().withStyle(net.minecraft.ChatFormatting.GOLD, net.minecraft.ChatFormatting.BOLD);
        text.append(Component.literal("\n"));
        text.append(entry.description().copy().withStyle(net.minecraft.ChatFormatting.WHITE));
        text.append("\n").append(ActionStateText.label(entry.visualState()).copy().withStyle(net.minecraft.ChatFormatting.GRAY));
        switch (entry) {
            case AbilityActionBarEntry abilityEntry -> {
                AbilityView ability = abilityEntry.ability();
                text.append(Component.literal("\n\n"));
                text.append(ClientText.count(ability.usesRemaining(), "gui.veiled.uses_remaining")
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
                text.append(Component.literal("\n"));
                boolean required = ability.choiceRequirement() == net.methanium.veiled.game.ability.ChoiceRequirement.REQUIRED;
                text.append(Component.translatable(required ? "gui.veiled.required" : "gui.veiled.optional")
                    .withStyle(required ? net.minecraft.ChatFormatting.YELLOW : net.minecraft.ChatFormatting.GRAY));
                if (ability.nightDecisionState() != NightDecisionState.NOT_APPLICABLE) {
                    text.append(Component.literal("\n"));
                    text.append(Component.translatable(decisionTranslationKey(ability.nightDecisionState()))
                        .withStyle(decisionColor(ability.nightDecisionState())));
                }
            }
            case PromptActionBarEntry promptEntry -> {
                boolean required = promptEntry.prompt().choiceRequirement() == net.methanium.veiled.game.ability.ChoiceRequirement.REQUIRED;
                text.append(Component.literal("\n\n"));
                text.append(Component.translatable(required ? "gui.veiled.required" : "gui.veiled.optional")
                    .withStyle(required ? net.minecraft.ChatFormatting.YELLOW : net.minecraft.ChatFormatting.GRAY));
            }
            case NominationActionBarEntry nomination -> {
                text.append(Component.literal("\n\n"));
                text.append(ClientText.count(nomination.nomination().remainingNominations(), "gui.veiled.nominations_remaining").withStyle(net.minecraft.ChatFormatting.GRAY));
            }
            case EarlyEndActionBarEntry ignored -> { }
        }
        return text;
    }

    private static net.minecraft.ChatFormatting decisionColor(NightDecisionState state) {
        return switch (state) {
            case UNRESOLVED -> net.minecraft.ChatFormatting.YELLOW;
            case SELECTED -> net.minecraft.ChatFormatting.GREEN;
            case PASSED, NOT_APPLICABLE -> net.minecraft.ChatFormatting.GRAY;
        };
    }

    private static String decisionTranslationKey(NightDecisionState state) {
        return switch (state) {
            case UNRESOLVED -> "gui.veiled.decision.unresolved";
            case SELECTED -> "gui.veiled.decision.selected";
            case PASSED -> "gui.veiled.decision.passed";
            case NOT_APPLICABLE -> throw new IllegalArgumentException("No visible decision state");
        };
    }

    @Override
    public void refreshFromView() {
        var view = ClientGameState.view();
        if (view != null) interaction.reconcile(view);
        followActiveAction = true;
        if (pickingRecipient() && recipientCandidates.equals(eligibleRecipients().stream().collect(
                java.util.stream.Collectors.toMap(candidate -> candidate.id(), candidate -> candidate.name())))) return;
        boolean searching = pickingRecipient() && getFocused() == recipientSearchBox;
        rebuildWidgets();
        if (searching) setFocused(recipientSearchBox);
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
        var definition = popupDefinition();
        if (definition != null) {
            ItemPopupLayout layout = popupLayout(definition);
            if ("inspect_item".equals(selectedPopupAction)
                    && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                Slot target = menu.slots.stream().filter(candidate -> candidate.isActive()
                    && candidate.index != menu.popupSourceMenuSlot()
                    && event.x() >= leftPos + candidate.x && event.x() < leftPos + candidate.x + 16
                    && event.y() >= topPos + candidate.y && event.y() < topPos + candidate.y + 16)
                    .findFirst().orElse(null);
                if (target != null) {
                    String instanceId = target.getItem().get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE);
                    if (instanceId != null) {
                        try {
                            sendPopupAction("inspect_item", null, UUID.fromString(instanceId));
                            return true;
                        } catch (IllegalArgumentException malformed) {
                            // Cancel inspection and allow ordinary inventory input.
                        }
                    }
                }
                selectedPopupAction = null;
            }
            if (containsPopup(layout, event.x(), event.y())) {
                int pageDirection = popupPageDirection(layout, event.x(), event.y());
                if (pageDirection != 0 && definition.itemKind() == net.methanium.veiled.game.item.ItemKind.DOCUMENT_FOLDER
                        && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                    int next = menu.popupPage() + pageDirection;
                    if (next >= 0 && next < 5) {
                        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                            new net.methanium.veiled.network.payload.inventory.ChangeItemPopupPagePayload(menu.containerId,
                                menu.popupSessionId(), menu.popupGeneration(), next));
                    }
                    return true;
                }
                int cell = popupCellAt(layout, event.x(), event.y());
                if (cell >= 0 && definition.cells().get(cell) instanceof ItemPopupDefinition.PopupCell.Action) {
                    String actionId = ((ItemPopupDefinition.PopupCell.Action) definition.cells().get(cell)).actionId();
                    if (actionNeedsRecipient(actionId) || actionId.equals("inspect_item")) {
                        selectedPopupAction = actionId;
                        if (actionNeedsRecipient(actionId)) {
                            selectedRecipient = null;
                            recipientSearch = "";
                            recipientPage = 0;
                            rebuildWidgets();
                            setFocused(recipientSearchBox);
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
        if (handleDiagramClick(event)) return true;
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    protected boolean handlePopupClick(Slot slot, int menuSlot, int mouseButton, ContainerInput input) {
        if (input != ContainerInput.PICKUP || mouseButton != 1 || slot == null
                || !menu.isPlayerInventorySlot(menuSlot)) return false;
        var stack = slot.getItem();
        if (stack.isEmpty() || ItemPopupDefinition.forKind(net.methanium.veiled.item.VeiledItems.kind(stack.getItem())) == null) {
            return false;
        }
        String rawId = stack.get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE);
        if (rawId == null) return true;
        try {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                new net.methanium.veiled.network.payload.inventory.SetActiveItemPopupPayload(menu.containerId,
                    UUID.fromString(rawId), menuSlot));
        } catch (IllegalArgumentException malformedIdentity) {
            return true;
        }
        return true;
    }

    @Override
    protected boolean hasClickedOutside(double mouseX, double mouseY, int left, int top) {
        var definition = popupDefinition();
        if (definition != null && containsPopup(popupLayout(definition), mouseX, mouseY)) return false;
        return super.hasClickedOutside(mouseX, mouseY, left, top);
    }

    private ItemPopupDefinition popupDefinition() {
        if (!menu.isPopupOpen()) return null;
        int sourceSlot = menu.popupSourceMenuSlot();
        if (sourceSlot < 0 || sourceSlot >= menu.slots.size()) return null;
        return ItemPopupDefinition.forKind(net.methanium.veiled.item.VeiledItems.kind(menu.getSlot(sourceSlot).getItem().getItem()));
    }

    private ItemPopupLayout popupLayout(ItemPopupDefinition definition) {
        int sourceSlot = menu.popupSourceMenuSlot();
        return sourceSlot == net.methanium.veiled.server.item.VeiledInventoryMenu.OFFHAND_INDEX
            ? ItemPopupLayout.forOffhand(width, height, player.getMainArm(), definition.cells().size())
            : ItemPopupLayout.forHotbarSlot(width, height, sourceSlot, definition.cells().size());
    }

    private void positionPopupSlots(ItemPopupLayout layout, ItemPopupDefinition definition) {
        int storageIndex = 0;
        for (var cell : definition.cells()) {
            if (!(cell instanceof ItemPopupDefinition.PopupCell.Storage)) continue;
            Slot slot = menu.popupSlot(storageIndex);
            ((SlotPositionAccess) slot).veiled$setPosition(layout.cellX(
                definition.cells().indexOf(cell)) + 2 - leftPos, layout.cellY() + 3 - topPos);
            storageIndex++;
        }
    }

    private static boolean containsPopup(ItemPopupLayout layout, double x, double y) {
        return x >= layout.x() - 12 && x < layout.x() + layout.width() + 12
            && y >= layout.y() - 12 && y < layout.y() + 22;
    }

    private static int popupPageDirection(ItemPopupLayout layout, double x, double y) {
        if (y < layout.y() || y >= layout.y() + 22) return 0;
        if (x >= layout.x() - 12 && x < layout.x()) return -1;
        if (x >= layout.x() + layout.width() && x < layout.x() + layout.width() + 12) return 1;
        return 0;
    }

    private static int popupCellAt(ItemPopupLayout layout, double x, double y) {
        if (x < layout.x() + 1 || x >= layout.x() + layout.width() - 1
                || y < layout.y() || y >= layout.y() + 20) return -1;
        int index = (int) ((x - layout.x() - 1) / 20);
        return index >= 0 && index < layout.cellCount() ? index : -1;
    }

    private boolean pickingRecipient() {
        return selectedPopupAction != null && actionNeedsRecipient(selectedPopupAction);
    }

    private List<net.methanium.veiled.network.view.PlayerPublicView> eligibleRecipients() {
        var view = ClientGameState.view();
        return view == null ? List.of() : view.players().stream()
            .filter(candidate -> candidate.alive() && !candidate.id().equals(view.selfId())).toList();
    }

    private int recipientBottom() { return Math.min(height - 8, HotbarLayout.y(height) - 30); }
    private int recipientRows() { return Math.max(1, (recipientBottom() - 112) / 22); }

    private List<net.methanium.veiled.network.view.PlayerPublicView> filteredRecipients() {
        return eligibleRecipients().stream().filter(candidate -> candidate.name().toLowerCase(java.util.Locale.ROOT)
            .contains(recipientSearch.toLowerCase(java.util.Locale.ROOT))).toList();
    }

    private void initRecipientPicker() {
        actionBarSlots.clear();
        int w = Math.min(300, width - 16), x = (width - w) / 2, bottom = recipientBottom();
        var candidates = eligibleRecipients();
        recipientCandidates = candidates.stream().collect(java.util.stream.Collectors.toMap(candidate -> candidate.id(), candidate -> candidate.name()));
        var selected = candidates.stream().filter(candidate -> candidate.id().equals(selectedRecipient)).findFirst().orElse(null);
        if (selected == null) selectedRecipient = null;
        var filtered = filteredRecipients();
        int count = recipientRows();
        recipientPage = Math.clamp(recipientPage, 0, Math.max(0, (filtered.size() - 1) / count));
        recipientSearchBox = addRenderableWidget(new EditBox(font, x, 26, w, 20,
            Component.translatable("screen.veiled.recipient.search")));
        recipientSearchBox.setHint(Component.translatable("screen.veiled.recipient.search"));
        recipientSearchBox.setValue(recipientSearch);
        recipientSearchBox.setResponder(value -> {
            recipientSearch = value;
            recipientPage = 0;
            rebuildWidgets();
            setFocused(recipientSearchBox);
        });
        int start = recipientPage * count;
        for (int i = start; i < Math.min(filtered.size(), start + count); i++) {
            var candidate = filtered.get(i);
            var name = Component.literal(candidate.name());
            var row = addRenderableWidget(Button.builder(Component.literal(candidate.id().equals(selectedRecipient) ? "> " : "")
                .append(name), ignored -> { selectedRecipient = candidate.id(); rebuildWidgets(); })
                .bounds(x, 50 + (i - start) * 22, w, 20).build());
            row.setTooltip(Tooltip.create(name));
            if (candidate.id().equals(selectedRecipient)) setFocused(row);
        }
        addRenderableWidget(Button.builder(Component.literal("<"), ignored -> { recipientPage--; rebuildWidgets(); })
            .bounds(x, bottom - 64, 30, 20).build()).active = recipientPage > 0;
        addRenderableWidget(Button.builder(Component.literal(">"), ignored -> { recipientPage++; rebuildWidgets(); })
            .bounds(x + w - 30, bottom - 64, 30, 20).build()).active = start + count < filtered.size();
        var selection = Component.translatable("screen.veiled.recipient.selected", selected == null
            ? Component.translatable("screen.veiled.recipient.none") : Component.literal(selected.name()));
        var confirm = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.recipient.confirm").append(": ")
            .append(selection), ignored -> {
            if (eligibleRecipients().stream().noneMatch(candidate -> candidate.id().equals(selectedRecipient))) return;
            sendPopupAction(selectedPopupAction, selectedRecipient);
            rebuildWidgets();
        }).bounds(x, bottom - 42, w, 20).build());
        confirm.setTooltip(Tooltip.create(selection));
        confirm.active = selected != null;
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> {
            selectedPopupAction = null;
            rebuildWidgets();
        }).bounds(x, bottom - 20, w, 20).build());
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!pickingRecipient()) return super.mouseScrolled(x, y, horizontal, vertical);
        recipientPage += vertical > 0 ? -1 : vertical < 0 ? 1 : 0;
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
        sendPopupAction(actionId, recipient, null);
    }

    private void sendPopupAction(String actionId, UUID recipient, UUID targetItemId) {
        if (menu.popupSessionId() == null) return;
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
            new net.methanium.veiled.network.payload.inventory.PopupActionPayload(menu.containerId, menu.popupSessionId(),
                menu.popupGeneration(), UUID.randomUUID(), actionId, recipient, targetItemId));
        selectedPopupAction = null;
    }

    private boolean handleDiagramClick(
        MouseButtonEvent event
    ) {
        if (event.button()
                != InputConstants.MOUSE_BUTTON_LEFT
                || !interaction.active()
                || interaction.pendingSubmission()) {
            return false;
        }

        VeiledScreenLayout layout =
            screenLayout();

        if (!layout.isDiagramInteractionPoint(
                event.x(),
                event.y()
        )) {
            return false;
        }

        DiagramPlayer target =
            diagram.playerAt(
                event.x(),
                event.y()
            );

        if (target == null) {
            return true;
        }

        var view = ClientGameState.view();

        if (view == null) {
            return true;
        }

        var player = view.players()
            .stream()
            .filter(value ->
                value.id().equals(
                    target.player().id()
                )
            )
            .findFirst()
            .orElse(null);

        if (player == null) {
            return true;
        }

        if (!interaction.snapshot().selected(player.id()) && !ClientTargetEligibility.evaluate(
                view,
                interaction.snapshot(),
                player
            ).selectable()) {
            return true;
        }

        interaction.clickPlayer(
            target.player().id()
        );

        if (interaction.rolePickerOpen()) {
            rolePickerPage = 0;
        }

        rebuildWidgets();
        return true;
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
        renderActionStates(graphics, mouseX, mouseY);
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

    private void renderActionStates(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (actionBarSlots.isEmpty()) return;
        if (minecraft.level != null) for (var slot : actionBarSlots) {
            var state = slot.entry().visualState();
            if (state != ActionBarVisualState.UNRESOLVED && state != ActionBarVisualState.BLOCKING_PROMPT) continue;
            var bounds = slot.bounds();
            if (bounds.contains(mouseX, mouseY) || isActiveEntry(slot.entry())
                    || minecraft.level.getGameTime() % 20 >= 10) continue;
            graphics.outline(bounds.left(), bounds.top(), bounds.width(), bounds.height(), 0xFFFFC44D);
        }
        UiRect rail = screenLayout().actionRail();
        Component label = Component.translatable("gui.veiled.actions_header");
        int y = Math.max(rail.top(), actionBarSlots.getFirst().bounds().top() - font.lineHeight - 4);
        graphics.text(font, label, rail.left() + (rail.width() - font.width(label)) / 2,
            y, 0xFFFFFFFF, true);
    }

    private boolean isActiveEntry(ActionBarEntry entry) {
        return entry instanceof AbilityActionBarEntry ability && ability.ability().instanceId().equals(interaction.activeAbilityId())
            || entry instanceof PromptActionBarEntry prompt && prompt.prompt().promptId().equals(interaction.activePromptId())
            || entry instanceof NominationActionBarEntry && interaction.snapshot().nomination();
    }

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
