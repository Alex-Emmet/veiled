package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientRosterSetupState;
import net.methanium.veiled.client.ClientText;
import net.methanium.veiled.network.payload.RolePoolOperation;
import net.methanium.veiled.network.payload.RolePoolOperationPayload;
import net.methanium.veiled.network.payload.SetRoleEnabledPayload;
import net.methanium.veiled.network.view.RoleSetupEntryView;
import net.methanium.veiled.network.view.RosterSetupView;
import net.methanium.veiled.network.payload.SetRosterCountsPayload;
import net.methanium.veiled.network.view.RoleSetupArchetypeView;
import net.methanium.veiled.game.role.RoleArchetype;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RosterSetupScreen extends Screen implements MatchSetupOwnedScreen {
    private final Screen back;
    private sealed interface SetupRow {
        record Header(String archetype) implements SetupRow {}
        record Role(RoleSetupEntryView entry) implements SetupRow {}
    }

    private int page;
    private int issuePage;
    public RosterSetupScreen() { this(null); }
    public RosterSetupScreen(Screen back) { super(Component.translatable("screen.veiled.roster_setup")); this.back = back; }
    @Override public void onClose() { minecraft.gui.setScreen(back); }

    public void refresh() { clearWidgets(); init(); }

    @Override
    protected void init() {
        RosterSetupView view = ClientRosterSetupState.view();
        if (view == null) return;
        addArchetypeControls(view);
        int listTop = listTop(view);
        int navigationY = navigationY();
        int backY = backY();
        if (!view.issues().isEmpty()) {
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.roster_setup.issue_details"), ignored ->
                minecraft.gui.setScreen(new RoleSetupIssueScreen(this, view.issues(), issuePage)))
                .bounds(width / 2 + 55, validationTop() + 20, 95, 20).build());
        }
        if (view.issues().size() > 1) {
            issuePage = Math.max(0, Math.min(issuePage, view.issues().size() - 1));
            if (issuePage > 0) {
                Button previousIssue = addRenderableWidget(Button.builder(Component.literal("‹"), ignored -> {
                issuePage--; refresh();
                }).bounds(width / 2 + 82, validationTop() - 2, 20, 20).build());
                previousIssue.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("gui.veiled.previous")));
            }
            if (issuePage + 1 < view.issues().size()) {
                Button nextIssue = addRenderableWidget(Button.builder(Component.literal("›"), ignored -> {
                issuePage++; refresh();
                }).bounds(width / 2 + 106, validationTop() - 2, 20, 20).build());
                nextIssue.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("gui.veiled.next")));
            }
        }
        int listBottom = validationTop() - 6;
        int pageSize = Math.max(1, (listBottom - listTop) / 22);
        List<SetupRow> rows = rows(view);
        int pages = Math.max(1, (rows.size() + pageSize - 1) / pageSize);
        page = Math.max(0, Math.min(page, pages - 1));
        int start = page * pageSize;
        int y = listTop;
        for (int index = start; index < Math.min(rows.size(), start + pageSize); index++) {
            if (rows.get(index) instanceof SetupRow.Header) {
                y += 22;
                continue;
            }
            RoleSetupEntryView entry = ((SetupRow.Role) rows.get(index)).entry();
            String mark = entry.enabled() ? "[x]" : "[ ]";
            Button checkbox = Button.builder(Component.literal(mark), ignored ->
                ClientPlayNetworking.send(new SetRoleEnabledPayload(entry.role().id(), !entry.enabled())))
                .bounds(width / 2 - 150, y, 30, 20).build();
            checkbox.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(
                entry.enabled() ? "tooltip.veiled.roster.role.disable" : "tooltip.veiled.roster.role.enable")));
            addRenderableWidget(checkbox);
            Component roleName = net.methanium.veiled.client.VeiledRoleText.roleName(entry.role());
            if (entry.guaranteed()) roleName = roleName.copy().append(" · ").append(Component.translatable("screen.veiled.roster_setup.guaranteed"));
            else if (entry.impossible()) roleName = roleName.copy().append(" · ").append(Component.translatable("screen.veiled.roster_setup.impossible"));
            Button roleButton = addRenderableWidget(Button.builder(roleName, ignored -> minecraft.gui.setScreen(
                    new RoleInfoScreen(this, entry.role())))
                .bounds(width / 2 - 116, y, 266, 20).build());
            roleButton.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                Component.translatable("tooltip.veiled.roster.role.open")));
            y += 22;
        }
        if (pages > 1) {
            if (page > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored -> {
                page--; refresh();
            }).bounds(width / 2 - 150, navigationY, 70, 20).build());
            if (page + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored -> {
                page++; refresh();
            }).bounds(width / 2 + 80, navigationY, 70, 20).build());
        }
        int controlsY = controlsY();
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.roster_setup.enable_all"),
            ignored -> sendOperation(RolePoolOperation.ENABLE_ALL))
            .bounds(width / 2 - 150, controlsY, 96, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.roster_setup.disable_all"),
            ignored -> sendOperation(RolePoolOperation.DISABLE_ALL))
            .bounds(width / 2 - 50, controlsY, 96, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.roster_setup.apply_preset"),
            ignored -> minecraft.gui.setScreen(new RosterPresetScreen(this, view.presets())))
            .bounds(width / 2 + 50, controlsY, 100, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(width / 2 - 100, backY, 200, 20).build());
    }

    private void addArchetypeControls(RosterSetupView view) {
        int y = 48;
        for (RoleSetupArchetypeView summary : view.archetypes()) {
            RoleArchetype archetype = RoleArchetype.valueOf(summary.archetype());
            Button decrease = addRenderableWidget(Button.builder(Component.literal("-"), ignored ->
                changeArchetypeCount(view, archetype, -1))
                .bounds(width / 2 - 40, y, 20, 20).build());
            decrease.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                Component.translatable("tooltip.veiled.roster.count.decrease")));
            Button increase = addRenderableWidget(Button.builder(Component.literal("+"), ignored ->
                changeArchetypeCount(view, archetype, 1))
                .bounds(width / 2 - 15, y, 20, 20).build());
            increase.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                Component.translatable("tooltip.veiled.roster.count.increase")));
            y += 22;
        }
    }

    private void sendOperation(RolePoolOperation operation) {
        ClientPlayNetworking.send(new RolePoolOperationPayload(operation));
    }

    private int listTop(RosterSetupView view) {
        return 70 + view.archetypes().size() * 22 + 8;
    }

    private int validationTop() { return height - 128; }
    private int navigationY() { return height - 94; }
    private int controlsY() { return height - 70; }
    private int backY() { return height - 46; }

    private static Component archetypeName(String archetype) {
        return Component.translatable("archetype.veiled." + archetype.toLowerCase(Locale.ROOT));
    }

    private Component validationIssue(String message) {
        if (font.width(message) <= 300) return Component.literal(message);
        String shortened = message;
        while (!shortened.isEmpty() && font.width(shortened + "...") > 300) {
            shortened = shortened.substring(0, shortened.length() - 1);
        }
        return Component.literal(shortened + "...");
    }

    private List<SetupRow> rows(RosterSetupView view) {
        List<SetupRow> rows = new ArrayList<>();
        for (RoleArchetype archetype : RoleArchetype.values()) {
            List<RoleSetupEntryView> roles = view.roles().stream()
                .filter(entry -> entry.role().archetype().equals(archetype.name())).toList();
            if (roles.isEmpty()) continue;
            rows.add(new SetupRow.Header(archetype.name()));
            roles.stream().map(SetupRow.Role::new).forEach(rows::add);
        }
        return rows;
    }

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        VeiledScreenText.title(graphics, font, title, width);
        RosterSetupView view = ClientRosterSetupState.view();
        if (view != null) {
            Component source = view.sourcePresetId() == null
                ? Component.translatable("screen.veiled.roster_setup.custom")
                : Component.translatable("screen.veiled.roster_setup.based_on", view.sourcePresetId());
            graphics.text(font, source, width / 2 - font.width(source) / 2, 22, 0xFFFFFFFF, true);
            Component players = ClientText.count(view.playerCount(), "screen.veiled.roster_setup.players");
            graphics.text(font, players, width / 2 - font.width(players) / 2, 34, 0xFFFFFFFF, false);
            int summaryY = 48;
            for (var summary : view.archetypes()) {
                Component line = archetypeName(summary.archetype()).copy().append(Component.literal("  " + summary.configuredCount()));
                graphics.text(font, line, width / 2 - 150, summaryY + 5, 0xFFFFFFFF, false);
                graphics.text(font, ClientText.count(summary.enabledCandidates(), "screen.veiled.roster_setup.enabled_candidates"), width / 2 + 55,
                    summaryY + 5, 0xFFFFFFFF, false);
                summaryY += 22;
            }
            int listTop = listTop(view);
            int pageSize = Math.max(1, (validationTop() - 6 - listTop) / 22);
            List<SetupRow> rows = rows(view);
            for (int index = page * pageSize; index < Math.min(rows.size(), (page + 1) * pageSize); index++) {
                if (rows.get(index) instanceof SetupRow.Header header) {
                    graphics.text(font, archetypeName(header.archetype()), width / 2 - 150,
                        listTop + (index - page * pageSize) * 22 + 6, 0xFFFFCC66, false);
                }
            }
            Component status = view.valid()
                ? Component.translatable("validation.veiled.configuration.valid")
                : Component.translatable("validation.veiled.configuration.invalid");
            int validationY = validationTop();
            graphics.text(font, status, width / 2 - 150, validationY,
                view.valid() ? 0xFF55FF55 : 0xFFFF5555, false);
            if (!view.issues().isEmpty()) {
                issuePage = Math.min(issuePage, view.issues().size() - 1);
                graphics.text(font, validationIssue(net.methanium.veiled.client.RoleSetupIssueText.message(view.issues().get(issuePage)).getString()), width / 2 - 150,
                    validationY + font.lineHeight + 2, 0xFFFF5555, false);
                if (view.issues().size() > 1) graphics.text(font,
                    Component.literal((issuePage + 1) + "/" + view.issues().size()), width / 2 + 126,
                    validationY, 0xFFAAAAAA, false);
            }
        }
    }

    private void changeArchetypeCount(RosterSetupView view, RoleArchetype target, int delta) {
        int villagers = configuredCount(view, RoleArchetype.VILLAGER);
        int burdeners = configuredCount(view, RoleArchetype.BURDENER);
        int accomplices = configuredCount(view, RoleArchetype.ACCOMPLICE);
        int instigators = configuredCount(view, RoleArchetype.INSTIGATOR);
        switch (target) {
            case VILLAGER -> villagers += delta;
            case BURDENER -> burdeners += delta;
            case ACCOMPLICE -> accomplices += delta;
            case INSTIGATOR -> instigators += delta;
        }
        if (villagers < 0 || burdeners < 0 || accomplices < 0 || instigators < 0) return;
        ClientPlayNetworking.send(new SetRosterCountsPayload(villagers, burdeners, accomplices, instigators));
    }

    private int configuredCount(RosterSetupView view, RoleArchetype archetype) {
        return view.archetypes().stream()
            .filter(summary -> summary.archetype().equals(archetype.name()))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("Missing archetype summary: " + archetype))
            .configuredCount();
    }
}
