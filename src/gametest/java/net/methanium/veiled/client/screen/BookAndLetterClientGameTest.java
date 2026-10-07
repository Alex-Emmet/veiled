package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.Map;
import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.ClientBookReferenceState;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

@SuppressWarnings("UnstableApiUsage")
public final class BookAndLetterClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().createServer(); var connection = world.connect()) {
            context.waitFor(client -> ClientBookReferenceState.view() != null && client.player != null);
            boolean witchAvailable = context.computeOnClient(client -> ClientBookReferenceState.view().availableRoleIds().contains("witch"));
            world.runOnServer(server -> ServerRuntime.get(server).setRoleEnabled("witch", true));
            try {
                context.waitFor(client -> ClientBookReferenceState.view().availableRoleIds().contains("witch"));
                context.runOnClient(client -> {
                    if (ClientGameState.view() != null) throw new AssertionError("Waiting player unexpectedly has private game state");
                    var lobby = new VeiledScreen(client.player);
                    client.gui.setScreen(lobby);
                });
                context.waitTick();
                context.runOnClient(client -> {
                    var lobby = (VeiledScreen) client.gui.screen();
                    var lobbyLayout = (VeiledScreenLayout) invoke(lobby, "screenLayout");
                    var bookButton = lobbyLayout.bookAndLettersButton();
                    lobby.mouseClicked(click(bookButton.left() + bookButton.width() / 2,
                        bookButton.top() + bookButton.height() / 2), false);
                    if (!(client.gui.screen() instanceof BookAndLetterScreen)) {
                        throw new AssertionError("Lobby book button did not open the book");
                    }
                    var screen = (BookAndLetterScreen) client.gui.screen();
                    var menu = screen.getMenu();
                    var firstHotbar = menu.slots.get(net.minecraft.world.inventory.InventoryMenu.USE_ROW_SLOT_START);
                    if (firstHotbar.x != HotbarLayout.hotbarSlotX(0)
                            || firstHotbar.y != HotbarLayout.hotbarSlotY()) {
                        throw new AssertionError("Role Book hotbar slot was not relocated");
                    }
                    var offhand = menu.slots.get(net.minecraft.world.inventory.InventoryMenu.SHIELD_SLOT);
                    if (offhand.x != HotbarLayout.offhandSlotX(client.player.getMainArm())
                            || offhand.y != HotbarLayout.offhandSlotY()) {
                        throw new AssertionError("Role Book offhand slot was not relocated");
                    }
                    var reference = ClientBookReferenceState.view();
                    var layout = (RoleBookLayout.Layout) field(screen, "bookLayout");
                    for (var chapter : RoleArchetype.values()) {
                        if (RoleBookRoleList.roles(reference, chapter).isEmpty()) throw new AssertionError("Missing waiting chapter " + chapter);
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
                    var letters = (LetterStack) field(screen, "letters");
                    @SuppressWarnings("unchecked")
                    var placements = (List<LetterStackLayout.Placement>) field(letters, "placements");
                    if (placements.size() != 1 || placements.getFirst().model().kind() != LetterKind.ROSTER) {
                        throw new AssertionError("Waiting screen did not show exactly the roster letter");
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
                        @SuppressWarnings("unchecked")
                        var scrolls = (Map<String, Integer>) field(letters, "scrollLines");
                        int y = top + (span.line() - scrolls.getOrDefault(front.model().id(), 0)) * client.font.lineHeight + 1;
                        if (letters.actionAt(x, y) instanceof LetterAction.OpenRole role && role.roleId().equals("witch")) {
                            screen.mouseClicked(click(x, y), false);
                            if (field(screen, "chapter") != RoleArchetype.ACCOMPLICE || !field(screen, "selectedRoleId").equals("witch")) {
                                throw new AssertionError("Role link did not open Witch in its chapter");
                            }
                            @SuppressWarnings("unchecked")
                            var pages = (List<List<net.methanium.veiled.network.view.RolePublicView>>) field(screen, "rolePages");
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
                world.runOnServer(server -> ServerRuntime.get(server).setRoleEnabled("witch", false));
                context.waitFor(client -> !ClientBookReferenceState.view().availableRoleIds().contains("witch"));
                context.runOnClient(client -> {
                    var screen = (BookAndLetterScreen) client.gui.screen();
                    if (!field(screen, "selectedRoleId").equals("witch")) throw new AssertionError("Disabling a role removed it from the book");
                    var letters = (LetterStack) field(screen, "letters");
                    @SuppressWarnings("unchecked")
                    var models = (Map<String, LetterModel>) field(letters, "models");
                    boolean staleLink = models.values().stream().flatMap(model -> model.paragraphs().stream())
                        .flatMap(paragraph -> paragraph.spans().stream())
                        .anyMatch(span -> span.action() instanceof LetterAction.OpenRole role && role.roleId().equals("witch"));
                    if (staleLink) throw new AssertionError("Open roster letter did not refresh after a public update");
                    screen.onClose();
                });
            } finally {
                world.runOnServer(server -> ServerRuntime.get(server).setRoleEnabled("witch", witchAvailable));
            }
        }
    }

    private static MouseButtonEvent click(int x, int y) {
        return new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
    }

    private static Object field(Object target, String name) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    private static void setField(Object target, String name, Object value) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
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

    private static Object invoke(Object target, String name, Class<?>[] parameterTypes, Object[] arguments) {
        try {
            var method = target.getClass().getDeclaredMethod(name, parameterTypes);
            method.setAccessible(true);
            return method.invoke(target, arguments);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }
}
