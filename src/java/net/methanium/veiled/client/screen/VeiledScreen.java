package net.methanium.veiled.client.screen;

import java.util.UUID;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.meeting.MeetingState;

public final class VeiledScreen
        extends HotbarInventoryScreen implements LiveVeiledScreen {
    private final PlayerDiagramRenderer diagram = new PlayerDiagramRenderer();
<<<<<<< HEAD
    private final java.util.UUID initialAbility;
=======
    private final DiagramInteractionController interaction = new DiagramInteractionController();
    private int rolePickerPage;
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
    public VeiledScreen(Player player) {
        this(player, null);
    }
    public VeiledScreen(Player player, java.util.UUID initialAbility) {
        super(
            player,
            Component.translatable(
                "screen.veiled.main"
            )
        );
        this.initialAbility = initialAbility;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        var view = ClientGameState.view();
        if (view != null) {
            int margin = 8;
            diagram.extract(graphics, minecraft, view,
                new DiagramViewport(margin, 28, width - margin, HotbarLayout.diagramBottom(height)));
        }
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    protected void initVeiledWidgets() {
        var view = ClientGameState.view();

        if (view == null) return;

        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.roles"), ignored ->
            minecraft.gui.setScreen(new RoleGuideScreen(this, 0)))
            .bounds(8, 8, 70, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.knowledge"), ignored ->
            minecraft.gui.setScreen(new KnowledgeScreen(this)))
            .bounds(8, 31, 90, 20).build());

        var abilities = view.abilities().stream().filter(ability -> ability.manual())
            .filter(ability -> ability.availableNow() || ability.selectedTarget() != null
                || ability.nightDecisionState() == net.methanium.veiled.game.action.NightDecisionState.PASSED)
            .toList();
        var prompts = view.prompts().stream().filter(net.methanium.veiled.network.view.PendingPromptView::canAnswer).toList();
        boolean canNominate = view.phase() == MatchPhase.MEETING
            && view.meeting().state() == MeetingState.DISCUSSION;
        int count = abilities.size() + prompts.size() + (canNominate ? 1 : 0);
        int index = 0;
        for (var ability : abilities) {
            String label = ability.id().substring(0, Math.min(2, ability.id().length())).toUpperCase(java.util.Locale.ROOT);
            Button icon = Button.builder(Component.literal(label), ignored -> {
                interaction.activate(ability);
                rebuildWidgets();
            }).bounds(HotbarLayout.abilityX(width, count, index++), HotbarLayout.abilityY(height),
                HotbarLayout.ABILITY_SIZE, HotbarLayout.ABILITY_SIZE).build();
            icon.setTooltip(Tooltip.create(abilityTooltip(ability)));
            addRenderableWidget(icon);
        }
        for (var prompt : prompts) {
            String label = prompt.abilityId() == null ? "?"
                : prompt.abilityId().substring(0, Math.min(2, prompt.abilityId().length())).toUpperCase(java.util.Locale.ROOT);
            addRenderableWidget(Button.builder(Component.literal(label), ignored -> {
                interaction.activate(prompt);
                rebuildWidgets();
            }).bounds(HotbarLayout.abilityX(width, count, index++), HotbarLayout.abilityY(height),
                HotbarLayout.ABILITY_SIZE, HotbarLayout.ABILITY_SIZE).build());
        }
        if (canNominate) {
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.nominate"), ignored -> {
                interaction.activateNomination();
                rebuildWidgets();
            }).bounds(HotbarLayout.abilityX(width, count, index), HotbarLayout.abilityY(height), 34,
                HotbarLayout.ABILITY_SIZE).build());
        }

        if (interaction.active()) {
            int y = HotbarLayout.abilityY(height) - 24;
            int x = width / 2 - 104;
            if (interaction.targetSpec() != null && interaction.targetSpec().kind() ==
                    net.methanium.veiled.game.ability.TargetInputKind.PLAYER_LIST
                    || interaction.targetSpec() != null && interaction.targetSpec().kind() ==
                    net.methanium.veiled.game.ability.TargetInputKind.GUESS_LIST) {
                Button submit = Button.builder(Component.translatable("gui.veiled.submit_count", interaction.selectedCount()),
                    ignored -> { interaction.submitDraft(); rebuildWidgets(); })
                    .bounds(x + 154, y, 68, 20).build();
                submit.active = interaction.canSubmit();
                addRenderableWidget(submit);
            }
            if (interaction.optional() && (interaction.activePromptId() != null
                    || view.phase() == MatchPhase.NIGHT_SELECTION)) {
                addRenderableWidget(Button.builder(Component.translatable("gui.veiled.pass"), ignored -> {
                    interaction.pass(); rebuildWidgets();
                }).bounds(x + 76, y, 54, 20).build());
            }
            if (interaction.clearAvailable()) {
                addRenderableWidget(Button.builder(Component.translatable("gui.veiled.clear"), ignored -> {
                    interaction.clear(); rebuildWidgets();
                }).bounds(x, y, 54, 20).build());
            }
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.cancel"), ignored -> {
                interaction.cancel(); rebuildWidgets();
            }).bounds(x + 58, y, 54, 20).build());
        }

        if (interaction.rolePickerOpen()) {
            var candidates = view.roleGuide().stream()
                .filter(net.methanium.veiled.network.view.RoleGuideEntryView::guessable)
                .map(net.methanium.veiled.network.view.RoleGuideEntryView::role)
                .sorted(java.util.Comparator.comparing(role -> Component.translatable(role.name()).getString(),
                    String.CASE_INSENSITIVE_ORDER)).toList();
            int pageSize = 8;
            int pages = Math.max(1, (candidates.size() + pageSize - 1) / pageSize);
            rolePickerPage = Math.max(0, Math.min(rolePickerPage, pages - 1));
            int start = rolePickerPage * pageSize;
            int y = 58;
            for (int roleIndex = start; roleIndex < Math.min(candidates.size(), start + pageSize); roleIndex++) {
                var role = candidates.get(roleIndex);
                int roleY = y;
                addRenderableWidget(Button.builder(Component.translatable(role.name()), ignored -> {
                    interaction.chooseRole(role.id()); rebuildWidgets();
                }).bounds(width - 132, roleY, 124, 18).build());
                y += 20;
            }
            if (rolePickerPage > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored -> {
                rolePickerPage--; rebuildWidgets();
            }).bounds(width - 132, y, 60, 18).build());
            if (rolePickerPage + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored -> {
                rolePickerPage++; rebuildWidgets();
            }).bounds(width - 68, y, 60, 18).build());
        }
    }

    private Component abilityTooltip(net.methanium.veiled.network.view.AbilityView ability) {
        var text = Component.translatable(ability.name()).copy()
            .append(Component.literal("\n"))
            .append(Component.translatable(ability.description()))
            .append(Component.literal("\n"))
            .append(Component.translatable("gui.veiled.uses_remaining", ability.usesRemaining()))
            .append(Component.literal("\n"))
            .append(Component.translatable(ability.choiceRequirement() ==
                net.methanium.veiled.game.ability.ChoiceRequirement.REQUIRED
                    ? "gui.veiled.required" : "gui.veiled.optional"));
        if (ability.nightDecisionState() != net.methanium.veiled.game.action.NightDecisionState.NOT_APPLICABLE) {
            String stateKey = switch (ability.nightDecisionState()) {
                case UNRESOLVED -> "gui.veiled.decision.unresolved";
                case SELECTED -> "gui.veiled.decision.selected";
                case PASSED -> "gui.veiled.decision.passed";
                case NOT_APPLICABLE -> throw new IllegalStateException();
            };
            text.append(Component.literal("\n")).append(Component.translatable(stateKey));
        }
        return text;
    }

    @Override
    public void refreshFromView() {
        var view = ClientGameState.view();
        if (view != null) interaction.reconcile(view);
        rebuildWidgets();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        if (event.button() != 0 || !interaction.active()) return false;
        DiagramPlayer target = diagram.playerAt(event.x(), event.y());
        if (target == null) return false;
        var spec = interaction.targetSpec();
        var view = ClientGameState.view();
        var player = view == null ? null : view.players().stream()
            .filter(value -> value.id().equals(target.player().id())).findFirst().orElse(null);
        if (player != null && spec != null
                && (spec.livingOnly() && !player.alive()
                    || !spec.allowSelf() && player.id().equals(view.selfId()))) return true;
        interaction.clickPlayer(target.player().id());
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
        if (interaction.active()) {
            Component titleText = Component.translatable("gui.veiled.nominate");
            if (view != null && interaction.activeAbilityId() != null) {
                titleText = view.abilities().stream()
                    .filter(ability -> ability.instanceId().equals(interaction.activeAbilityId()))
                    .findFirst().<Component>map(ability -> Component.translatable(ability.name())).orElse(titleText);
            } else if (view != null) {
                titleText = view.prompts().stream()
                    .filter(prompt -> prompt.canAnswer() && prompt.abilityName() != null)
                    .filter(prompt -> prompt.promptId().equals(interaction.activePromptId()))
                    .findFirst().<Component>map(prompt -> Component.translatable(prompt.abilityName())).orElse(titleText);
            }
            if (view != null && interaction.rolePickerOpen()) {
                UUID selectedPlayer = interaction.rolePlayer();
                if (selectedPlayer != null) titleText = view.players().stream()
                    .filter(player -> player.id().equals(selectedPlayer))
                    .findFirst().<Component>map(player -> Component.literal(player.name())).orElse(titleText);
            }
            Component subtitle;
            if (interaction.rolePickerOpen()) subtitle = Component.translatable("gui.veiled.select_role");
            else if (interaction.selectedCount() > 0) subtitle = Component.translatable("gui.veiled.selection_progress",
                interaction.selectedCount(), interaction.targetSpec().maximumPlayers());
            else subtitle = Component.translatable("gui.veiled.select_player");
            graphics.text(font, titleText, width / 2 - font.width(titleText) / 2, height / 2 - 11,
                0xFFFFFFFF, true);
            graphics.text(font, subtitle, width / 2 - font.width(subtitle) / 2, height / 2 + 2,
                0xFFFFFFFF, true);
        } else if (view != null && view.nightComplete()
                && (view.phase() == MatchPhase.NIGHT_SELECTION || view.phase() == MatchPhase.NIGHT_RESOLUTION)) {
            Component center = Component.translatable("gui.veiled.night_complete");
            graphics.text(font, center, width / 2 - font.width(center) / 2, height / 2 - 5, 0xFFFFFFFF, true);
        }
        if (view != null) diagram.extractTooltip(graphics, minecraft, view, mouseX, mouseY);
    }

    private void renderSummary(
        GuiGraphicsExtractor graphics
    ) {
        var view = ClientGameState.view();
        if (view == null) return;
        Component phase = Component.translatable("phase.veiled." + view.phase().name().toLowerCase(java.util.Locale.ROOT));
        Component preset = Component.translatable("screen.veiled.preset", view.publicPreset().id());
        graphics.text(font, phase, width - 10 - font.width(phase), 10, 0xFFFFFFFF, true);
        graphics.text(font, preset, width - 10 - font.width(preset), 10 + font.lineHeight + 3, 0xFFFFFFFF, true);
        long possible = view.roleGuide().stream()
            .filter(net.methanium.veiled.network.view.RoleGuideEntryView::guessable).count();
        Component roleCount = Component.translatable("screen.veiled.role_count", possible);
        graphics.text(font, roleCount, width - 10 - font.width(roleCount), 10 + 2 * (font.lineHeight + 3),
            0xFFFFFFFF, true);
        graphics.text(
            font,
            Component.translatable(view.alive() ? "status.veiled.alive" : "status.veiled.dead"),
            12,
            height - 32,
            view.alive() ? 0xFF55FF55 : 0xFFFF5555,
            false
        );
    }

}
