package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientRoleSetupState;
import net.methanium.veiled.network.payload.RolePoolOperation;
import net.methanium.veiled.network.payload.RolePoolOperationPayload;
import net.methanium.veiled.network.payload.SetRoleEnabledPayload;
import net.methanium.veiled.network.view.RoleSetupEntryView;
import net.methanium.veiled.network.view.RoleSetupView;
import net.methanium.veiled.network.view.RoleSetupAvailability;
import net.methanium.veiled.game.role.RoleArchetype;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RoleSetupScreen extends Screen {
    private sealed interface SetupRow {
        record Header(String archetype) implements SetupRow {}
        record Role(RoleSetupEntryView entry) implements SetupRow {}
    }

    private int page;
    public RoleSetupScreen() { super(Component.translatable("screen.veiled.role_setup")); }

    public void refresh() { clearWidgets(); init(); }

    @Override
    protected void init() {
        RoleSetupView view = ClientRoleSetupState.view();
        if (view == null) return;
        int listTop = listTop(view);
        int navigationY = navigationY();
        int backY = backY();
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
            String mark = entry.selectable() ? (entry.selected() ? "[x]" : "[ ]") : "[-]";
            Button checkbox = Button.builder(Component.literal(mark), ignored ->
                ClientPlayNetworking.send(new SetRoleEnabledPayload(entry.role().id(), !entry.selected())))
                .bounds(width / 2 - 150, y, 30, 20).build();
            checkbox.active = entry.selectable();
            addRenderableWidget(checkbox);
            Component roleName = net.methanium.veiled.client.VeiledRoleText.roleName(entry.role());
            if (!entry.selectable()) roleName = roleName.copy().withStyle(net.minecraft.ChatFormatting.STRIKETHROUGH);
            addRenderableWidget(Button.builder(roleName, ignored -> minecraft.gui.setScreen(
                    new RoleInfoScreen(this, entry.role(), net.methanium.veiled.client.screen.RoleInfoMode.PREMATCH_SETUP)))
                .bounds(width / 2 - 116, y, 266, 20).build());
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
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.role_setup.enable_all"),
            ignored -> sendOperation(RolePoolOperation.ENABLE_ALL_PRESET))
            .bounds(width / 2 - 150, controlsY, 96, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.role_setup.disable_all"),
            ignored -> sendOperation(RolePoolOperation.DISABLE_ALL_PRESET))
            .bounds(width / 2 - 50, controlsY, 96, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.role_setup.reset"),
            ignored -> sendOperation(RolePoolOperation.RESET))
            .bounds(width / 2 + 50, controlsY, 100, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> minecraft.gui.setScreen(null))
            .bounds(width / 2 - 100, backY, 200, 20).build());
    }

    private void sendOperation(RolePoolOperation operation) {
        ClientPlayNetworking.send(new RolePoolOperationPayload(operation));
    }

    private int listTop(RoleSetupView view) {
        return 48 + view.archetypes().size() * (font.lineHeight + 2) + 8;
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

    private List<SetupRow> rows(RoleSetupView view) {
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
        RoleSetupView view = ClientRoleSetupState.view();
        if (view != null) {
            Component preset = Component.translatable("screen.veiled.role_setup.preset",
                view.presetId() == null ? "-" : view.presetId());
            graphics.text(font, preset, width / 2 - font.width(preset) / 2, 22, 0xFFFFFFFF, true);
            Component players = Component.translatable("screen.veiled.role_setup.players", view.playerCount());
            graphics.text(font, players, width / 2 - font.width(players) / 2, 34, 0xFFFFFFFF, false);
            int summaryY = 48;
            for (var summary : view.archetypes()) {
                Component line = archetypeName(summary.archetype()).copy().append(
                    Component.literal("  preset " + summary.presetCount()
                        + "  enabled " + summary.selectedCandidates()));
                graphics.text(font, line, width / 2 - 150, summaryY, 0xFFFFFFFF, false);
                summaryY += font.lineHeight + 2;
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
                ? Component.translatable("screen.veiled.role_setup.valid")
                : Component.translatable("screen.veiled.role_setup.invalid");
            int validationY = validationTop();
            graphics.text(font, status, width / 2 - 150, validationY,
                view.valid() ? 0xFF55FF55 : 0xFFFF5555, false);
            if (!view.valid() && !view.issues().isEmpty()) {
                graphics.text(font, validationIssue(view.issues().get(0).message()), width / 2 - 150,
                    validationY + font.lineHeight + 2, 0xFFFF5555, false);
            }
        }
    }
}
