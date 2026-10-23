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
    private final VerticalScrollState instructionScroll = new VerticalScrollState();
    private int instructionHeight;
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

        addRenderableWidget(Button.builder(Component.literal("?"), ignored -> minecraft.gui.setScreen(new DiagramLegendScreen(this)))
            .bounds(layout.actionRail().right() - 18, 28, 18, 18).build())
            .setTooltip(Tooltip.create(Component.translatable("gui.veiled.diagram.help")));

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
            var reference = net.methanium.veiled.client.ClientBookReferenceState.view();
            var availableRoles = (reference == null ? java.util.stream.Stream.<String>empty() : reference.availableRoleIds().stream())
                .map(net.methanium.veiled.client.ClientBookReferenceState::role)
                .flatMap(java.util.Optional::stream)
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
        int pages = Math.max(1, (entries.size() + grid.pageSize() - 1) / grid.pageSize());
        if (followActiveAction) {
            for (int i = 0; i < entries.size(); i++) {
                var entry = entries.get(i);
                if (isActiveEntry(entry)) {
                    actionPage = i / grid.pageSize();
                    break;
                }
            }
            followActiveAction = false;
        }
        actionPage = Math.clamp(actionPage, 0, pages - 1);
        int start = actionPage * grid.pageSize();
        for (int i = start; i < Math.min(entries.size(), start + grid.pageSize()); i++) {
            var entry = entries.get(i);
            var bounds = VeiledActionLayout.actionSlot(grid.bounds(), grid.columns(), i - start);
            var icon = ActionIconResolver.resolve(minecraft, entry.presentationId()).orElse(null);
            var button = addRenderableWidget(new ActionButton(bounds, entry, icon, ignored -> activate(entry)));
            button.active = entry.interactive();
            button.setTooltip(Tooltip.create(actionTooltip(entry)));
            actionBarSlots.add(new ActionBarSlot(entry, bounds));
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

    private List<VeiledActionSelectorScreen.Control> selectorControls(boolean includeContext) {
        var controls = new ArrayList<VeiledActionSelectorScreen.Control>();
        if (includeContext) controls.addAll(contextControls());
        var view = ClientGameState.view();
        if (view != null) for (var entry : actionBarEntries(view)) controls.add(new VeiledActionSelectorScreen.Control(
            entry.name(), actionTooltip(entry), entry.interactive(), () -> activate(entry)));
        return controls;
    }

    private List<VeiledActionSelectorScreen.Control> contextControls() {
        var controls = new ArrayList<VeiledActionSelectorScreen.Control>();
        var view = ClientGameState.view();
        if (!interaction.active() || view == null) return controls;
        var spec = interaction.targetSpec();
        if (spec != null && (spec.kind() == TargetInputKind.PLAYER_LIST || spec.kind() == TargetInputKind.GUESS_LIST)) {
            controls.add(new VeiledActionSelectorScreen.Control(Component.translatable("gui.veiled.submit_count", interaction.selectedCount()),
                Component.translatable("tooltip.veiled.action.submit"), !interaction.pendingSubmission() && interaction.canSubmit(),
                () -> { interaction.submitDraft(); rebuildWidgets(); }));
        }
        if (interaction.optional() && (interaction.activePromptId() != null || view.phase() == MatchPhase.NIGHT_SELECTION)) {
            controls.add(new VeiledActionSelectorScreen.Control(Component.translatable("gui.veiled.pass"),
                Component.translatable("tooltip.veiled.action.pass"), !interaction.pendingSubmission(),
                () -> { interaction.pass(); rebuildWidgets(); }));
        }
        if (interaction.clearAvailable()) controls.add(new VeiledActionSelectorScreen.Control(Component.translatable("gui.veiled.clear"),
            Component.translatable("tooltip.veiled.action.clear"), !interaction.pendingSubmission(),
            () -> { interaction.clear(); rebuildWidgets(); }));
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
        if (!entry.interactive()) return;
        followActiveAction = true;
        instructionScroll.reset();
        switch (entry) {
            case AbilityActionBarEntry ability -> { resetRolePickerState(); interaction.activate(ability.ability()); }
            case PromptActionBarEntry prompt -> { resetRolePickerState(); interaction.activate(prompt.prompt()); }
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
        return VeiledScreenLayout.calculate(width, height, interaction.rolePickerOpen() || interaction.directionPickerOpen(), interaction.active());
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

        if (!ClientTargetEligibility.evaluate(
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
        renderActionStates(graphics);
        var currentView = ClientGameState.view();

        graphics.text(
            font,
            title,
            width / 2
                - font.width(title) / 2,
            12,
            0xFFFFFFFF,
            true
        );

        renderSummary(graphics);
        var view = ClientGameState.view();
        DiagramPoint diagramCenter = diagram.center();
        double centerX = diagramCenter == null ? width / 2.0 : diagramCenter.centerX();
        double centerY = diagramCenter == null ? height / 2.0 : diagramCenter.centerY();
        if (interaction.active()) {
            renderInstructionPanel(graphics, ActionInstructionText.from(activeActionTitle(), interaction),
                screenLayout().instructionPanel(width), mouseX, mouseY);
        } else if (view != null
                && (view.phase() == MatchPhase.NIGHT_SELECTION || view.phase() == MatchPhase.NIGHT_RESOLUTION)) {
            long unresolved = ClientNightInput.from(view).total();
            Component center = unresolved > 0 ? ClientText.count(unresolved, "gui.veiled.choices_remaining")
                : Component.translatable("gui.veiled.night_choices_complete");
            graphics.text(font, center, (int) Math.round(centerX - font.width(center) / 2.0),
                (int) Math.round(centerY - 5), 0xFFFFFFFF, true);
        }
        if (view != null) diagram.extractTooltip(graphics, minecraft, view, interaction.snapshot(), mouseX, mouseY);
    }

    private Component activeActionTitle() {
        var view = ClientGameState.view();
        if (view != null) for (var entry : actionBarEntries(view)) if (isActiveEntry(entry)) return entry.name();
        return Component.translatable("gui.veiled.nominate");
    }

    private void renderInstructionPanel(GuiGraphicsExtractor graphics, ActionInstructionModel model, UiRect bounds,
            int mouseX, int mouseY) {
        graphics.fill(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), 0xD0141820);
        var content = new ArrayList<Component>();
        content.add(model.title());
        content.add(model.instruction());
        if (!model.progress().getString().isEmpty()) content.add(model.progress());
        var view = ClientGameState.view();
        if (view != null) {
            var snapshot = interaction.snapshot();
            var names = view.players().stream().filter(player -> snapshot.selected(player.id()) || player.id().equals(snapshot.rolePlayer()))
                .map(player -> {
                    String role = interaction.guessedRole(player.id());
                    Component name = Component.literal(player.name());
                    if (role != null) return name.copy().append(": ").append(net.methanium.veiled.client.ClientBookReferenceState.role(role)
                        .<Component>map(value -> Component.translatable(value.name())).orElse(Component.literal(role)));
                    return name;
                }).toList();
            if (!names.isEmpty()) {
                var selected = Component.empty();
                for (var name : names) { if (!selected.getString().isEmpty()) selected.append(", "); selected.append(name); }
                content.add(selected);
            }
        }
        instructionHeight = content.stream().mapToInt(text -> font.split(text, Math.max(1, bounds.width() - 14)).size()
            * (font.lineHeight + 2)).sum() + 10;
        instructionScroll.clamp(instructionHeight, bounds.height());
        int y = bounds.top() + 5 - instructionScroll.offset();
        graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        for (var text : content) for (var line : font.split(text, Math.max(1, bounds.width() - 14))) {
            graphics.text(font, line, bounds.left() + 7, y, 0xFFFFFFFF, false);
            y += font.lineHeight + 2;
        }
        graphics.disableScissor();
        if (bounds.contains(mouseX, mouseY)) graphics.setComponentTooltipForNextFrame(font, content, mouseX, mouseY);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (interaction.active()) {
            var bounds = screenLayout().instructionPanel(width);
            if (bounds.contains(x, y)) return instructionScroll.scroll(vertical, instructionHeight, bounds.height());
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }

    private void renderActionStates(GuiGraphicsExtractor graphics) {
        for (ActionBarSlot slot : actionBarSlots) {
            UiRect bounds = slot.bounds();
            if (isActiveEntry(slot.entry())) graphics.outline(bounds.left() - 2, bounds.top() - 2,
                bounds.width() + 4, bounds.height() + 4, 0xFF55FFFF);
            Component marker = ActionStateText.compact(slot.entry().visualState());
            if (marker.getString().isEmpty()) continue;
            graphics.text(font, marker, bounds.right() - font.width(marker) - 1,
                bounds.top() - 2, 0xFFFFFFFF, true);
        }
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
        Component phase = ClientText.phase(view.phase());
        var counts = view.publicRoster();
        Component rosterTitle = Component.translatable("screen.veiled.roster.base");
        Component goodCounts = Component.empty()
            .append(ClientText.count(counts.villagers(), "screen.veiled.roster.villager"))
            .append(Component.literal(" · "))
            .append(ClientText.count(counts.burdeners(), "screen.veiled.roster.burdener"));
        Component evilCounts = Component.empty()
            .append(ClientText.count(counts.accomplices(), "screen.veiled.roster.accomplice"))
            .append(Component.literal(" · "))
            .append(ClientText.count(counts.instigators(), "screen.veiled.roster.instigator"));
        var reference = net.methanium.veiled.client.ClientBookReferenceState.view();
        int possible = reference == null ? 0 : reference.availableRoleIds().size();
        Component roleCount = ClientText.count(possible, "screen.veiled.role_count");
        int xRight = width - 10;
        int y = 10;
        drawRight(graphics, phase, xRight, y);
        y += font.lineHeight + 3;
        drawRight(graphics, rosterTitle, xRight, y);
        y += font.lineHeight + 3;
        drawRight(graphics, goodCounts, xRight, y);
        y += font.lineHeight + 3;
        drawRight(graphics, evilCounts, xRight, y);
        y += font.lineHeight + 3;
        drawRight(graphics, roleCount, xRight, y);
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

    private void drawRight(GuiGraphicsExtractor graphics, Component text, int right, int y) {
        graphics.text(font, text, right - font.width(text), y, 0xFFFFFFFF, true);
    }

}
