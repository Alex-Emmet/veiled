package net.methanium.veiled.client.screen.book.workspace;
import net.methanium.veiled.client.screen.inventory.VeiledScreen;

import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterAction;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.methanium.veiled.client.screen.recap.MatchRecapScreen;

import net.methanium.veiled.client.screen.inventory.HotbarScreenTestAccess;

import java.util.List;
import java.util.Map;
import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

@SuppressWarnings("UnstableApiUsage")
public final class BookAndLetterClientGameTest implements FabricClientGameTest {
    private static void assertTranslatedRolePagination(net.minecraft.client.Minecraft client,
            net.methanium.veiled.network.view.reference.BookReferenceView reference) {
        var original = net.minecraft.locale.Language.getInstance();
        for (var marker : BookScreenTestAccess.cartographerMarkers()) {
            if (client.getResourceManager().getResource(marker).isEmpty()) throw new AssertionError("Missing " + marker);
        }
        try {
            for (String locale : List.of("en_us", "de_de")) {
                net.minecraft.locale.Language.inject(net.minecraft.client.resources.language.ClientLanguage.loadFrom(
                    client.getResourceManager(), List.of("en_us", locale), false));
                for (int[] size : new int[][] {{320, 240}, {426, 240}, {640, 360}, {854, 480}}) {
                    var bounds = RoleBookLayout.calculate(size[0], size[1]).leftBody();
                    for (var chapter : RoleBookSection.values()) {
                        var roles = chapter.entries(reference);
                        var pages = RoleBookRoleList.paginate(reference, roles, bounds, client.font);
                        if (pages.stream().mapToInt(List::size).sum() != roles.size()) throw new AssertionError("Pagination removed catalogue roles");
                        for (var page : pages) {
                            int used = page.stream().mapToInt(role -> RoleBookRoleList.height(reference, role, client.font, bounds)).sum();
                            if (used > bounds.height()) throw new AssertionError("Eligibility labels overflow in " + locale + " at " + size[0] + "x" + size[1]
                                + ", bounds " + bounds + ", used " + used + ", roles " + page.stream().map(role -> role.id()).toList());
                        }
                    }
                }
            }
        } finally { net.minecraft.locale.Language.inject(original); }
    }
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            context.waitFor(client -> ClientBookReferenceState.view() != null && client.player != null);
            boolean witchAvailable = context.computeOnClient(client -> ClientBookReferenceState.view().availableRoleIds().contains("witch"));
            world.runOnServer(server -> ServerRuntime.get(server).configuration().setRoleEnabled("witch", true));
            try {
                context.waitFor(client -> ClientBookReferenceState.view().availableRoleIds().contains("witch"));
                context.runOnClient(client -> {
                    if (ClientGameState.view() != null) throw new AssertionError("Waiting player unexpectedly has private game state");
                    var menuBeforeBook = client.player.containerMenu;
                    var local = new LocalBookAndLetterScreen(client.player, null);
                    client.gui.setScreen(local);
                    if (client.gui.screen() != local || client.player.containerMenu != menuBeforeBook)
                        throw new AssertionError("Local book changed the authorized menu");
                    if (BookWorkspaceTestAccess.panel(local).closedModels().isEmpty() && !BookWorkspaceTestAccess.panel(local).lettersVisible())
                        throw new AssertionError("Local book did not prepare cached letters");
                    local.keyPressed(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_R, 0, 0));
                    if (client.gui.screen() != null || client.player.containerMenu != menuBeforeBook)
                        throw new AssertionError("Closing the local book changed the menu");
                    var lobby = new VeiledScreen(new net.methanium.veiled.server.item.inventory.VeiledInventoryMenu(
                        client.player.containerMenu.containerId, client.player.getInventory()), client.player,
                        net.minecraft.network.chat.Component.translatable("screen.veiled.main"));
                    client.gui.setScreen(lobby);
                });
                context.waitTick();
                context.runOnClient(client -> {
                    var lobby = (VeiledScreen) client.gui.screen();
                    var bookButton = BookScreenTestAccess.bookButton(invoke(lobby, "screenLayout"));
                    lobby.mouseClicked(click(bookButton.left() + bookButton.width() / 2,
                        bookButton.top() + bookButton.height() / 2), false);
                    if (!(client.gui.screen() instanceof BookAndLetterScreen)) {
                        throw new AssertionError("Lobby book button did not open the book");
                    }
                    var screen = (BookAndLetterScreen) client.gui.screen();
                    var menu = screen.getMenu();
                    var firstHotbar = menu.slots.get(net.minecraft.world.inventory.InventoryMenu.USE_ROW_SLOT_START);
                    if (firstHotbar.x != HotbarScreenTestAccess.hotbarSlotX(0)
                            || firstHotbar.y != HotbarScreenTestAccess.hotbarSlotY()) {
                        throw new AssertionError("Role Book hotbar slot was not relocated");
                    }
                    var offhand = menu.slots.get(net.minecraft.world.inventory.InventoryMenu.SHIELD_SLOT);
                    if (offhand.x != HotbarScreenTestAccess.offhandSlotX(client.player.getMainArm())
                            || offhand.y != HotbarScreenTestAccess.offhandSlotY()) {
                        throw new AssertionError("Role Book offhand slot was not relocated");
                    }
                    var reference = ClientBookReferenceState.view();
                    assertTranslatedRolePagination(client, reference);
                    var layout = (RoleBookLayout.Layout) field(screen, "bookLayout");
                    for (var chapter : RoleBookSection.values()) {
                        if (chapter.entries(reference).isEmpty()) throw new AssertionError("Missing waiting chapter " + chapter);
                        var marker = new RoleBookMarkerRenderer().bounds(layout.book(), chapter.ordinal(),
                            chapter == field(screen, "chapter"));
                        screen.mouseClicked(click(marker.left() + 1, marker.top() + 1), false);
                        if (field(screen, "chapter") != chapter) throw new AssertionError("Chapter marker did not select " + chapter);
                    }
                    invoke(screen, "openRole", new Class<?>[] { String.class }, new Object[] { "mayor" });
                    @SuppressWarnings("unchecked")
                    var detailPages = (RoleBookDetailRenderer.Pages) field(screen, "detailPages");
                    var body = layout.rightBody();
                    for (var link : detailPages.roleLinks()) {
                        if (link.bounds().left() < body.left() || link.bounds().right() > body.right()
                                || link.bounds().top() < body.top() || link.bounds().bottom() > body.bottom()) {
                            throw new AssertionError("Role link hitbox is outside the visible book body: " + link);
                        }
                    }
                    var roleLink = detailPages.roleLinks().stream().filter(link -> link.roleId().equals("general"))
                        .findFirst().orElseThrow(() -> new AssertionError("Mayor description has no General role link"));
                    setField(screen, "detailPage", roleLink.page());
                    var linkBounds = roleLink.bounds();
                    screen.mouseClicked(click(linkBounds.left() + 1, linkBounds.top() + 1), false);
                    if (!field(screen, "selectedRoleId").equals("general")) {
                        throw new AssertionError("Role description link did not navigate to General");
                    }
                    screen = exerciseEnvelopeLifecycle(screen);
                    var letters = (LetterStack) field(screen, "letters");
                    @SuppressWarnings("unchecked")
                    var placements = (List<LetterStackLayout.Placement>) field(letters, "placements");
                    @SuppressWarnings("unchecked")
                    var waitingLetters = (List<LetterModel>) field(screen, "letterModels");
                    if (waitingLetters.size() != 2 || !waitingLetters.stream().map(LetterModel::kind).collect(java.util.stream.Collectors.toSet())
                            .equals(java.util.Set.of(LetterKind.ROSTER, LetterKind.RULES))) {
                        throw new AssertionError("Waiting screen did not show the roster and current rules letters");
                    }
                    var front = placements.getLast();
                    var span = front.letter().text().spans().stream()
                        .filter(candidate -> candidate.action() instanceof LetterAction.OpenRole role && role.roleId().equals("witch"))
                        .findFirst().orElseThrow(() -> new AssertionError("Roster has no Witch role link"));
                    int inset = LetterStackLayout.TEXT_INSET;
                    int x = front.bounds().left() + inset + span.x() + 1;
                    int top = front.bounds().top() + inset;
                    // Exercise real scrolling and the explicit hit regions before clicking the link.
                    for (int step = 0; step < 200; step++) {
                        int scroll = ClientLetterPresentationStore.get().state(front.model().id()).scrollLine;
                        int y = top + (span.line() - scroll) * client.font.lineHeight + 1;
                        if (letters.actionAt(x, y) instanceof LetterAction.OpenRole role && role.roleId().equals("witch")) {
                            screen.mouseClicked(click(x, y), false);
                            if (field(screen, "chapter") != RoleBookSection.ACCOMPLICE || !field(screen, "selectedRoleId").equals("witch")) {
                                throw new AssertionError("Role link did not open Witch in its chapter");
                            }
                            @SuppressWarnings("unchecked")
                            var pages = (List<List<RoleBookSection.Entry>>) field(screen, "rolePages");
                            int page = (int) field(screen, "roleListPage");
                            if (pages.get(page).stream().noneMatch(candidate -> candidate.id().equals("witch"))) {
                                throw new AssertionError("Linked role is not visible on the selected list page");
                            }
                            if (field(screen, "detailPages") == null) throw new AssertionError("Linked role has no details");
                            return;
                        }
                        screen.mouseScrolled(front.bounds().left() + inset, top, 0, -1);
                    }
                    throw new AssertionError("Could not reach the roster role link by scrolling");
                });
                world.runOnServer(server -> {
                    var player = server.getPlayerList().getPlayers().getFirst();
                    player.getInventory().setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE));
                    player.getInventory().setItem(40, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIRT));
                    player.inventoryMenu.broadcastChanges();
                });
                context.waitFor(client -> client.player.getInventory().getItem(0).is(net.minecraft.world.item.Items.STONE)
                    && client.player.getOffhandItem().is(net.minecraft.world.item.Items.DIRT));
                context.runOnClient(client -> {
                    var screen = (BookAndLetterScreen) client.gui.screen();
                    int hotbarX = HotbarScreenTestAccess.x(screen.width);
                    int hotbarY = HotbarScreenTestAccess.y(screen.height);
                    screen.mouseClicked(click(hotbarX + HotbarScreenTestAccess.hotbarSlotX(0) + 8, hotbarY + HotbarScreenTestAccess.hotbarSlotY() + 8), false);
                    screen.mouseReleased(click(hotbarX + HotbarScreenTestAccess.hotbarSlotX(0) + 8, hotbarY + HotbarScreenTestAccess.hotbarSlotY() + 8));
                    if (!screen.getMenu().getCarried().is(net.minecraft.world.item.Items.STONE)) {
                        throw new AssertionError("Envelope dock swallowed hotbar inventory click");
                    }
                    screen.mouseClicked(click(hotbarX + HotbarScreenTestAccess.hotbarSlotX(0) + 8, hotbarY + HotbarScreenTestAccess.hotbarSlotY() + 8), false);
                    screen.mouseReleased(click(hotbarX + HotbarScreenTestAccess.hotbarSlotX(0) + 8, hotbarY + HotbarScreenTestAccess.hotbarSlotY() + 8));
                    int offhandX = hotbarX + HotbarScreenTestAccess.offhandSlotX(client.player.getMainArm()) + 8;
                    int offhandY = hotbarY + HotbarScreenTestAccess.offhandSlotY() + 8;
                    screen.mouseClicked(click(offhandX, offhandY), false);
                    screen.mouseReleased(click(offhandX, offhandY));
                    if (!screen.getMenu().getCarried().is(net.minecraft.world.item.Items.DIRT)) {
                        throw new AssertionError("Envelope dock swallowed offhand inventory click");
                    }
                    screen.mouseClicked(click(offhandX, offhandY), false);
                    screen.mouseReleased(click(offhandX, offhandY));
                });
                world.runOnServer(server -> ServerRuntime.get(server).configuration().setRoleEnabled("witch", false));
                context.waitFor(client -> !ClientBookReferenceState.view().availableRoleIds().contains("witch"));
                context.waitFor(client -> {
                    @SuppressWarnings("unchecked")
                    var models = (Map<String, LetterModel>) field(field(client.gui.screen(), "letters"), "models");
                    return models.values().stream().flatMap(model -> model.paragraphs().stream()).flatMap(paragraph -> paragraph.spans().stream())
                        .noneMatch(span -> span.action() instanceof LetterAction.OpenRole role && role.roleId().equals("witch"));
                });
                context.runOnClient(client -> {
                    var screen = (BookAndLetterScreen) client.gui.screen();
                    if (!field(screen, "selectedRoleId").equals("witch")) throw new AssertionError("Disabling a role removed it from the book");
                    @SuppressWarnings("unchecked")
                    var rolePages = (List<List<RoleBookSection.Entry>>) field(screen, "rolePages");
                    int selectedPage = (int) field(screen, "roleListPage");
                    if (rolePages.get(selectedPage).stream().noneMatch(role -> role.id().equals("witch")))
                        throw new AssertionError("Eligibility update moved the selected role off its visible page");
                    var letters = (LetterStack) field(screen, "letters");
                    @SuppressWarnings("unchecked")
                    var models = (Map<String, LetterModel>) field(letters, "models");
                    boolean staleLink = models.values().stream().flatMap(model -> model.paragraphs().stream())
                        .flatMap(paragraph -> paragraph.spans().stream())
                        .anyMatch(span -> span.action() instanceof LetterAction.OpenRole role && role.roleId().equals("witch"));
                    if (staleLink) throw new AssertionError("Open roster letter did not refresh after a public update");
                    int scroll = ClientLetterPresentationStore.get().state("roster").scrollLine;
                    screen.onClose();
                    var rebuilt = new BookAndLetterScreen<>(client.player.containerMenu, client.player, client.gui.screen());
                    client.gui.setScreen(rebuilt);
                    if (ClientLetterPresentationStore.get().state("roster").scrollLine != scroll) {
                        throw new AssertionError("Reopening the book lost the roster scroll position");
                    }
                    rebuilt.onClose();
                });
                for (int scale : List.of(1, 2)) {
                    context.runOnClient(client -> {
                        client.options.guiScale().set(scale);
                        client.resizeGui();
                        ClientLetterPresentationStore.get().state("roster").open();
                        var screen = new BookAndLetterScreen<>(client.player.containerMenu, client.player, client.gui.screen());
                        client.gui.setScreen(screen);
                        screen = exerciseEnvelopeLifecycle(screen);
                        invoke(screen, "closeLetter", new Class<?>[] { String.class }, new Object[] { "roster" });
                    });
                    context.waitTick();
                    context.takeScreenshot("veiled-envelopes-scale-" + scale);
                    context.runOnClient(client -> client.gui.screen().onClose());
                }
                context.runOnClient(client -> LetterInteractionChecks.run());
                LetterInteractionChecks.checkProjectedRole(context);
                context.runOnClient(client -> exercisePostMatchSummary());
            } finally {
                world.runOnServer(server -> ServerRuntime.get(server).configuration().setRoleEnabled("witch", witchAvailable));
            }
        }
    }

    private static void exercisePostMatchSummary() {
        var client = net.minecraft.client.Minecraft.getInstance();
        var reference = ClientBookReferenceState.view();
        var result = new net.methanium.veiled.network.view.recap.GameResultView("GOOD", "test", "screen.veiled.result.title",
            List.of(new net.methanium.veiled.network.view.recap.FinalPlayerView(client.player.getUUID(), "VeiledTest", "chef", "imp", false)), List.of(), List.of());
        var view = new net.methanium.veiled.network.view.gameplay.PlayerGameView(java.util.UUID.randomUUID(), client.player.getUUID(),
            net.methanium.veiled.game.session.state.MatchPhase.GAME_END, 1, 0, reference.roles().getFirst(), List.of(), true, false, 0,
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), reference.baseRoster(), null, null, null, null, null, result);
        ReferenceProtocolFixture.receive(view.matchId(), reference, null, null);
        ClientGameState.update(view);
        ClientGameState.clearLiveSession();
        ReferenceProtocolFixture.receive(net.methanium.veiled.network.payload.documents.BookReferencePayload.WAITING, reference, null, view.matchId());
        if (ClientBookReferenceState.viewForMatch(view.matchId()) != reference)
            throw new AssertionError("Waiting publication discarded the historical match reference");
        var key = new net.methanium.veiled.presentation.recap.model.RecapKey(net.methanium.veiled.client.setup.ClientRoomState.view().roomEpoch(), view.matchId());
        net.methanium.veiled.client.recap.ClientMatchRecapStore.awaiting(view.matchId());
        client.gui.setScreen(null);
        net.methanium.veiled.client.recap.ClientMatchRecapStore.available(new net.methanium.veiled.network.recap.RecapAvailablePayload(
            key, 999, 1, 1, net.methanium.veiled.network.recap.RecapDeliveryPurpose.LIVE_MATCH_END,
            net.methanium.veiled.presentation.recap.model.PersonalResult.WIN, net.methanium.veiled.game.content.role.definition.Team.GOOD, false, true));
        if (client.gui.screen() instanceof MatchRecapScreen) throw new AssertionError("Header opened the recap before return");
        net.methanium.veiled.client.recap.ClientMatchRecapStore.lifecycleAccepted(new net.methanium.veiled.network.payload.match.MatchLifecyclePayload(
            view.matchId(), 100, net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING));
        net.methanium.veiled.client.recap.ClientMatchRecapStore.tick();
        if (!(client.gui.screen() instanceof MatchRecapScreen recap) || !recap.key().equals(key))
            throw new AssertionError("Post-match recap did not open");
        var screen = new BookAndLetterScreen<>(client.player.containerMenu, client.player);
        client.gui.setScreen(screen);
        if (client.gui.screen() != screen) throw new AssertionError("Victory did not open the book");
        var book = screen;
        @SuppressWarnings("unchecked")
        var models = (List<LetterModel>) field(book, "letterModels");
        if (!models.stream().map(LetterModel::kind).toList().equals(List.of(LetterKind.ROSTER, LetterKind.RULES, LetterKind.RESULT_RULES, LetterKind.LAST_MATCH))) {
            throw new AssertionError("Post-match book retained private letters or omitted the recap envelope");
        }
        var envelope = models.stream().filter(model -> model.kind() == LetterKind.LAST_MATCH).findFirst().orElseThrow();
        if (!key.equals(envelope.recapKey()) || !ClientLetterPresentationStore.get().state(envelope.id()).closed)
            throw new AssertionError("Recap envelope was opened as paper or lost its identity");
        invoke(book, "openEnvelope", new Class<?>[] { String.class }, new Object[] { envelope.id() });
        if (!(client.gui.screen() instanceof MatchRecapScreen opened) || !opened.key().equals(key))
            throw new AssertionError("Recap envelope opened the wrong target");
        client.gui.setScreen(null);
        net.methanium.veiled.client.recap.ClientMatchRecapStore.clear();
        ClientGameState.clear();
    }

    private static BookAndLetterScreen exerciseEnvelopeLifecycle(BookAndLetterScreen screen) {
        var client = net.minecraft.client.Minecraft.getInstance();
        var letters = (LetterStack) field(screen, "letters");
        invoke(screen, "openEnvelope", new Class<?>[] { String.class }, new Object[] { "roster" });
        @SuppressWarnings("unchecked")
        var placements = (List<LetterStackLayout.Placement>) field(letters, "placements");
        var placed = placements.stream().filter(p -> p.model().id().equals("roster")).findFirst().orElseThrow();
        var paper = placed.bounds();
        var pose = (LetterPose) invoke(letters, "pose", new Class<?>[] { LetterStackLayout.Placement.class }, new Object[] { placed });
        double centerX = (paper.left() + paper.right()) / 2.0;
        double centerY = (paper.top() + paper.bottom()) / 2.0;
        double dx = paper.right() - 8 - centerX;
        double dy = paper.top() + 8 - centerY;
        int x = (int) Math.round(centerX + Math.cos(pose.rotation()) * dx - Math.sin(pose.rotation()) * dy);
        int y = (int) Math.round(centerY + Math.sin(pose.rotation()) * dx + Math.cos(pose.rotation()) * dy + pose.offsetY());
        screen.mouseClicked(click(x, y), false);
        var state = ClientLetterPresentationStore.get().state("roster");
        if (!state.closed || ((List<?>) field(letters, "placements")).stream()
                .anyMatch(p -> ((LetterStackLayout.Placement) p).model().id().equals("roster"))) {
            throw new AssertionError("Close corner did not remove roster from open papers");
        }
        var dock = (EnvelopeDock) field(screen, "envelopes");
        var layout = (EnvelopeDockLayout.Layout) field(dock, "layout");
        var rest = layout.placements().getFirst().restingBounds();
        x = rest.left() + 24;
        y = rest.top() + 10;
        if (!"roster".equals(dock.clickableAt(x, y))) throw new AssertionError("Closed roster has no envelope");
        screen.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_MIDDLE, 0)), false);
        if (!state.pinned) throw new AssertionError("Middle-click did not pin envelope");
        screen.onClose();
        var rebuilt = new BookAndLetterScreen<>(client.player.containerMenu, client.player, client.gui.screen());
        client.gui.setScreen(rebuilt);
        if (!state.closed || !state.pinned || ClientLetterPresentationStore.get().state("roster") != state) {
            throw new AssertionError("Reopening book lost envelope presentation state");
        }
        var rebuiltDock = (EnvelopeDock) field(rebuilt, "envelopes");
        if (!"roster".equals(rebuiltDock.clickableAt(x, y))) throw new AssertionError("Rebuilt envelope is not clickable");
        rebuilt.mouseClicked(click(x, y), false);
        if (state.closed || state.pinned) throw new AssertionError("Opening pinned envelope did not restore paper and clear pin");
        return rebuilt;
    }

    public static MouseButtonEvent click(int x, int y) {
        return new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
    }

    private record FieldTarget(Object target, java.lang.reflect.Field field) {}

    private static FieldTarget resolveField(Object target, String name) throws ReflectiveOperationException {
        if (target instanceof BookAndLetterScreen book) target = book.panel;
        if (target instanceof BookAndLettersPanel && java.util.Set.of("chapter", "selectedRoleId", "roleListPage", "detailPage").contains(name)) {
            var navigation = target.getClass().getDeclaredField("navigation");
            navigation.setAccessible(true);
            target = navigation.get(target);
        }
        if (target instanceof BookAndLettersPanel && java.util.Set.of("letterModels", "letters", "envelopes").contains(name)) {
            var workspace = target.getClass().getDeclaredField("workspace");
            workspace.setAccessible(true);
            target = workspace.get(target);
            if (name.equals("letterModels")) name = "models";
        }
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return new FieldTarget(target, field);
    }

    static Object field(Object target, String name) {
        try {
            var resolved = resolveField(target, name);
            return resolved.field().get(resolved.target());
        } catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }

    static void setField(Object target, String name, Object value) {
        try {
            var resolved = resolveField(target, name);
            resolved.field().set(resolved.target(), value);
        } catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }

    private static Object invoke(Object target, String name) {
        try {
            var method = target.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            return method.invoke(target);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    static Object invoke(Object target, String name, Class<?>[] parameterTypes, Object[] arguments) {
        if (target instanceof BookAndLetterScreen book) {
            if (name.equals("initVeiledWidgets")) { book.panel.init(book.width, book.height); return null; }
            target = book.panel;
        }
        try {
            var method = target.getClass().getDeclaredMethod(name, parameterTypes);
            method.setAccessible(true);
            return method.invoke(target, arguments);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }
}
