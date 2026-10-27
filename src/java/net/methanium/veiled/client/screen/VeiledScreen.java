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
        extends HotbarInventoryScreen implements LiveVeiledScreen, net.methanium.veiled.client.VeiledScreenInputPolicy {
    @Override public boolean allowMovement() { return true; }
    @Override public boolean allowGameplayHotkeys() { return true; }
    private static final Identifier BOOK_AND_LETTERS = Identifier.fromNamespaceAndPath("veiled", "ui/book_letters");
    private static final Identifier BOOK_AND_LETTERS_HIGHLIGHTED = Identifier.fromNamespaceAndPath("veiled", "ui/book_letters_highlighted");
    private final PlayerDiagramRenderer diagram = new PlayerDiagramRenderer();
    private final DiagramInteractionController interaction = new DiagramInteractionController();
    private final List<ActionBarSlot> actionBarSlots = new ArrayList<>();
    private int rolePickerPage;
    private int actionPage;
    private boolean followActiveAction;
    private String rolePickerSearch = "";
    public VeiledScreen(Player player) {
        super(
            player,
            Component.translatable(
                "screen.veiled.main"
            )
        );
    }

    @Override
    protected void extractVeiledBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        var view = ClientGameState.view();
        if (view != null) {
            diagram.extract(graphics, minecraft, view, screenLayout().diagram(), interaction.snapshot(), mouseX, mouseY);
        }
    }

    @Override
    protected void initVeiledWidgets() {
        var view = ClientGameState.view();
        actionBarSlots.clear();

        VeiledScreenLayout layout = screenLayout();
        if (net.methanium.veiled.client.ClientBookReferenceState.view() != null) {
            addBookAndLettersButton(layout);
        }

        if (view == null) return;

        UiRect actionRail = layout.actionRail();
        List<ActionBarEntry> entries = actionBarEntries(view);
        buildActionRail(actionRail, entries);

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
            var reference = net.methanium.veiled.client.ClientBookReferenceState.view();
            var availableRoles = (reference == null ? java.util.stream.Stream.<String>empty() : reference.availableRoleIds().stream())
                .map(net.methanium.veiled.client.ClientBookReferenceState::role)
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
        if (!interaction.active() || view == null) return controls;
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
        rebuildWidgets();
    }

    @Override public void actionRejected(String action) { interaction.actionRejected(action); rebuildWidgets(); }

    private VeiledScreenLayout screenLayout() {
        return VeiledScreenLayout.calculate(width, height, interaction.rolePickerOpen() || interaction.directionPickerOpen());
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (screenLayout().actionRail().contains(event.x(), event.y())) {
            return super.mouseClicked(event, doubleClick);
        }
        if (handleDiagramClick(event)) return true;
        return super.mouseClicked(event, doubleClick);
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
